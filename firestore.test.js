const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const crypto = require("node:crypto");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE = "alice_uid_1";
const BOB = "bob_uid_2";
const CHARLIE = "charlie_uid_3";
const ROOM_ID = "room_alpha_1";
const JOIN_CODE = "AB7K9Q";
const ROOM_PASSWORD = "FieldOps42";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function passwordProofHash(roomId, joinCode, rawPassword) {
  return crypto.createHash("sha256").update(`${roomId}:${joinCode}:${rawPassword}`).digest("hex");
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function baseMemberPayload(uid, roomId, role, memberUids, now) {
  return {
    userId: uid,
    roomId,
    displayName: uid === ALICE ? "Alice Ops" : uid === BOB ? "Bob Scout" : "Charlie Lead",
    callsign: uid === ALICE ? "ALPHA-1" : "BRAVO-2",
    photoUrl: "",
    role,
    appOnline: true,
    inRoomOnline: true,
    lastHeartbeatAt: now,
    voiceStatus: "connecting",
    networkQuality: "unknown",
    speaking: false,
    micMuted: true,
    micPermissionGranted: true,
    sharingLocation: false,
    hasLocation: false,
    latitude: 0.0,
    longitude: 0.0,
    altitudeMeters: 0.0,
    headingDeg: 0.0,
    accuracyMeters: 0.0,
    reactionEmoji: "",
    memberUids,
    roomStatus: "active",
    createdAt: now,
    updatedAt: now,
  };
}

test("Unauthenticated users cannot read or write any ROOMLY collection", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauth.collection("rooms").get());
  await assertFails(unauth.collection("room_directory").where("status", "==", "active").get());
  await assertFails(unauth.collection("room_invites").doc(JOIN_CODE).get());
  await assertFails(
    unauth.collection("users").doc(ALICE).set({
      userId: ALICE,
      displayName: "Sneaky",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Private profiles are owner-isolated and public profiles block bulk listing", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE).set({
      userId: ALICE,
      displayName: "Alice",
      callsign: "ALPHA-1",
      photoUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("public_profiles").doc(ALICE).set({
      userId: ALICE,
      displayName: "Alice",
      callsign: "ALPHA-1",
      photoUrl: "",
      appOnline: true,
      lastSeenAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).get());
  await assertFails(bobDb.collection("users").doc(ALICE).get());
  await assertSucceeds(bobDb.collection("public_profiles").doc(ALICE).get());
  await assertFails(bobDb.collection("public_profiles").get());
  await assertFails(
    bobDb.collection("public_profiles").doc(ALICE).update({
      displayName: "Spoofed",
      updatedAt: now,
    })
  );
});

test("V2 directory discovery, backend password proof check, heartbeat presence, and isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE).firestore();
  const bobDb = testEnv.authenticatedContext(BOB).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE).firestore();
  const now = new Date(Date.now() - 2000);

  // Alice creates password-protected room + directory + invite + secret + owner member
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("room_invites").doc(JOIN_CODE), {
    roomId: ROOM_ID,
    roomName: "Alpha Ridge",
    ownerId: ALICE,
    status: "active",
    passwordProtected: true,
    createdAt: now,
    updatedAt: now,
  });
  batch.set(aliceDb.collection("rooms").doc(ROOM_ID), {
    ownerId: ALICE,
    name: "Alpha Ridge",
    joinCode: JOIN_CODE,
    status: "active",
    voiceMode: "ptt",
    passwordProtected: true,
    activeSpeakerUid: "",
    activeSpeakerName: "",
    activeSpeakerPhotoUrl: "",
    memberUids: [ALICE],
    memberCount: 1,
    createdAt: now,
    updatedAt: now,
  });
  batch.set(aliceDb.collection("room_directory").doc(ROOM_ID), {
    roomId: ROOM_ID,
    ownerId: ALICE,
    name: "Alpha Ridge",
    joinCode: JOIN_CODE,
    status: "active",
    voiceMode: "ptt",
    memberUids: [ALICE],
    memberCount: 1,
    passwordProtected: true,
    createdAt: now,
    updatedAt: now,
  });
  batch.set(aliceDb.collection("rooms").doc(ROOM_ID).collection("security").doc("access"), {
    roomId: ROOM_ID,
    ownerId: ALICE,
    proofHash: passwordProofHash(ROOM_ID, JOIN_CODE, ROOM_PASSWORD),
    createdAt: now,
  });
  batch.set(
    aliceDb.collection("rooms").doc(ROOM_ID).collection("members").doc(ALICE),
    baseMemberPayload(ALICE, ROOM_ID, "owner", [ALICE], now)
  );
  await assertSucceeds(batch.commit());

  // Bob discovers room via room_directory, but cannot read secret hash or private room doc yet
  await assertSucceeds(bobDb.collection("room_directory").where("status", "==", "active").get());
  await assertFails(bobDb.collection("rooms").doc(ROOM_ID).collection("security").doc("access").get());
  await assertFails(bobDb.collection("rooms").doc(ROOM_ID).get());

  // Listing invites directly is still denied
  await assertFails(bobDb.collection("room_invites").get());

  // Wrong password join MUST be rejected by backend rules
  const wrongBatch = bobDb.batch();
  wrongBatch.set(bobDb.collection("rooms").doc(ROOM_ID).collection("join_attempts").doc(BOB), {
    userId: BOB,
    proofHash: passwordProofHash(ROOM_ID, JOIN_CODE, "WrongPass"),
    createdAt: now,
  });
  wrongBatch.update(bobDb.collection("rooms").doc(ROOM_ID), {
    memberUids: [ALICE, BOB],
    memberCount: 2,
    updatedAt: new Date(Date.now() - 1000),
  });
  wrongBatch.update(bobDb.collection("room_directory").doc(ROOM_ID), {
    memberUids: [ALICE, BOB],
    memberCount: 2,
    updatedAt: new Date(Date.now() - 1000),
  });
  wrongBatch.set(
    bobDb.collection("rooms").doc(ROOM_ID).collection("members").doc(BOB),
    baseMemberPayload(BOB, ROOM_ID, "member", [ALICE, BOB], new Date(Date.now() - 1000))
  );
  wrongBatch.update(
    bobDb.collection("rooms").doc(ROOM_ID).collection("members").doc(ALICE),
    {
      memberUids: [ALICE, BOB],
      roomStatus: "active",
      updatedAt: new Date(Date.now() - 1000),
    }
  );
  await assertFails(wrongBatch.commit());

  // Correct password join succeeds atomically without pre-reading rooms/{roomId}
  const joinBatch = bobDb.batch();
  joinBatch.set(bobDb.collection("rooms").doc(ROOM_ID).collection("join_attempts").doc(BOB), {
    userId: BOB,
    proofHash: passwordProofHash(ROOM_ID, JOIN_CODE, ROOM_PASSWORD),
    createdAt: new Date(Date.now() - 1000),
  });
  joinBatch.update(bobDb.collection("rooms").doc(ROOM_ID), {
    memberUids: [ALICE, BOB],
    memberCount: 2,
    updatedAt: new Date(Date.now() - 1000),
  });
  joinBatch.update(bobDb.collection("room_directory").doc(ROOM_ID), {
    memberUids: [ALICE, BOB],
    memberCount: 2,
    updatedAt: new Date(Date.now() - 1000),
  });
  joinBatch.set(
    bobDb.collection("rooms").doc(ROOM_ID).collection("members").doc(BOB),
    baseMemberPayload(BOB, ROOM_ID, "member", [ALICE, BOB], new Date(Date.now() - 1000))
  );
  joinBatch.update(
    bobDb.collection("rooms").doc(ROOM_ID).collection("members").doc(ALICE),
    {
      memberUids: [ALICE, BOB],
      roomStatus: "active",
      updatedAt: new Date(Date.now() - 1000),
    }
  );
  await assertSucceeds(joinBatch.commit());

  // Join attempts remain strictly unreadable
  await assertFails(bobDb.collection("rooms").doc(ROOM_ID).collection("join_attempts").doc(BOB).get());
  await assertFails(aliceDb.collection("rooms").doc(ROOM_ID).collection("join_attempts").doc(BOB).get());

  // Bob updates own heartbeat & GPS location with lastLocationAt; cannot spoof Alice's GPS
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_ID).collection("members").doc(BOB).update({
      sharingLocation: true,
      hasLocation: true,
      latitude: 37.7749,
      longitude: -122.4194,
      altitudeMeters: 16.0,
      headingDeg: 90.0,
      accuracyMeters: 5.5,
      lastLocationAt: new Date(Date.now() - 500),
      lastHeartbeatAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    bobDb.collection("rooms").doc(ROOM_ID).collection("members").doc(ALICE).update({
      latitude: 0.0,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Room chat messages: Alice and Bob can send/list with matching memberUids
  const aliceMsgRef = aliceDb.collection("rooms").doc(ROOM_ID).collection("messages").doc("msg_alice_1");
  await assertSucceeds(
    aliceMsgRef.set({
      roomId: ROOM_ID,
      senderUid: ALICE,
      senderName: "Alice Ops",
      senderCallsign: "ALPHA-1",
      senderPhotoUrl: "",
      text: "Checking in on chat!",
      memberUids: [ALICE, BOB],
      createdAt: new Date(Date.now() - 350),
    })
  );
  const bobMsgRef = bobDb.collection("rooms").doc(ROOM_ID).collection("messages").doc("msg_bob_1");
  await assertSucceeds(
    bobMsgRef.set({
      roomId: ROOM_ID,
      senderUid: BOB,
      senderName: "Bob Scout",
      senderCallsign: "BRAVO-2",
      senderPhotoUrl: "",
      text: "Copy that!",
      memberUids: [ALICE, BOB],
      createdAt: new Date(Date.now() - 300),
    })
  );
  await assertSucceeds(
    bobDb.collection("rooms").doc(ROOM_ID).collection("messages")
      .where("memberUids", "array-contains", BOB).get()
  );

  // Outsider Charlie cannot list or create messages
  await assertFails(
    charlieDb.collection("rooms").doc(ROOM_ID).collection("messages")
      .where("memberUids", "array-contains", CHARLIE).get()
  );
  await assertFails(
    charlieDb.collection("rooms").doc(ROOM_ID).collection("messages").add({
      roomId: ROOM_ID,
      senderUid: CHARLIE,
      senderName: "Charlie",
      senderCallsign: "",
      senderPhotoUrl: "",
      text: "Intrusion",
      memberUids: [ALICE, BOB, CHARLIE],
      createdAt: new Date(Date.now() - 250),
    })
  );

  // Messages are immutable (update denied even by sender)
  await assertFails(aliceMsgRef.update({ text: "Edited message" }));

  // Non-owner cannot delete another member's message; sender can delete own; owner can delete any
  await assertFails(bobDb.collection("rooms").doc(ROOM_ID).collection("messages").doc("msg_alice_1").delete());
  await assertSucceeds(bobMsgRef.delete());

  // Outsider Charlie cannot send signals or list members
  await assertFails(
    charlieDb.collection("rooms").doc(ROOM_ID).collection("signals").add({
      roomId: ROOM_ID,
      senderUid: CHARLIE,
      targetUid: ALICE,
      type: "offer",
      sdp: "v=0",
      sessionId: "sess_bad",
      createdAt: now,
    })
  );
  await assertFails(
    charlieDb.collection("rooms").doc(ROOM_ID).collection("members")
      .where("memberUids", "array-contains", CHARLIE).get()
  );

  // Alice closes room + directory + invite -> signals & chat locked
  const closeBatch = aliceDb.batch();
  closeBatch.update(aliceDb.collection("rooms").doc(ROOM_ID), {
    status: "closed",
    activeSpeakerUid: "",
    activeSpeakerName: "",
    activeSpeakerPhotoUrl: "",
    updatedAt: new Date(Date.now() - 100),
  });
  closeBatch.update(aliceDb.collection("room_directory").doc(ROOM_ID), {
    status: "closed",
    updatedAt: new Date(Date.now() - 100),
  });
  closeBatch.update(aliceDb.collection("room_invites").doc(JOIN_CODE), {
    status: "closed",
    updatedAt: new Date(Date.now() - 100),
  });
  await assertSucceeds(closeBatch.commit());

  await assertFails(
    aliceDb.collection("rooms").doc(ROOM_ID).collection("signals").add({
      roomId: ROOM_ID,
      senderUid: ALICE,
      targetUid: BOB,
      type: "offer",
      sdp: "v=0",
      sessionId: "sess_after_close",
      createdAt: new Date(Date.now() - 50),
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc(ROOM_ID).collection("messages").add({
      roomId: ROOM_ID,
      senderUid: ALICE,
      senderName: "Alice Ops",
      senderCallsign: "ALPHA-1",
      senderPhotoUrl: "",
      text: "After close",
      memberUids: [ALICE, BOB],
      createdAt: new Date(Date.now() - 50),
    })
  );
});
