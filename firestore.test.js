const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const OWNER_UID = "owner_uid_1";
const OWNER_EMAIL = "mohamedkarem126737@gmail.com";
const ALICE_UID = "alice_uid_1";
const ALICE_EMAIL = "alice@example.com";
const BOB_UID = "bob_uid_2";
const BOB_EMAIL = "bob@example.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").set({
      userId: ALICE_UID,
      title: "Secret",
      encryptedContent: "enc_payload_123456",
      passwordSalt: "salt_12345678",
      passwordHash: "hash_1234567890123456",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(unauthDb.collection("teamMembers").get());
  await assertFails(unauthDb.collection("appConfig").doc("announcement").get());
});

test("User profile create, partial update, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: ALICE_EMAIL, email_verified: true }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: BOB_EMAIL, email_verified: true }).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: ALICE_EMAIL,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Updated",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt mutation or ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot read or write Alice's profile
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ displayName: "Hacked", updatedAt: new Date(Date.now() - 500) }));
});

test("Locked memories CRUD and strict isolation (even bootstrap owner cannot read other users memories)", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: ALICE_EMAIL, email_verified: true }).firestore();
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const created = new Date(Date.now() - 10000);

  // Valid Kotlin create payload (no @DocumentId `id` key)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").set({
      userId: ALICE_UID,
      title: "Private Journal",
      encryptedContent: "iv_and_ciphertext_base64_payload",
      passwordSalt: "random_salt_1234",
      passwordHash: "pbkdf2_hash_value_12345678",
      createdAt: created,
      updatedAt: created,
    })
  );

  // List own memories succeeds
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("memories").get());

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").update({
      title: "Private Journal v2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost `id` field or future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_2").set({
      id: "mem_2",
      userId: ALICE_UID,
      title: "Bad",
      encryptedContent: "cipher",
      passwordSalt: "random_salt_1234",
      passwordHash: "pbkdf2_hash_value_12345678",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_3").set({
      userId: ALICE_UID,
      title: "Future",
      encryptedContent: "cipher",
      passwordSalt: "random_salt_1234",
      passwordHash: "pbkdf2_hash_value_12345678",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Even the owner cannot read or modify Alice's private memories
  await assertFails(ownerDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").get());
  await assertFails(ownerDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(ownerDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").delete());

  // Alice can delete her own memory
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").delete());
});

test("Team member RBAC: bootstrap owner manages roles, spoofed unverified email rejected, non-owner restricted", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const spoofedOwnerDb = testEnv.authenticatedContext("spoof_uid", { email: OWNER_EMAIL, email_verified: false }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: ALICE_EMAIL, email_verified: true }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, { email: BOB_EMAIL, email_verified: true }).firestore();
  const created = new Date(Date.now() - 10000);

  // Spoofed unverified owner rejected
  await assertFails(
    spoofedOwnerDb.collection("teamMembers").doc("dev_alice").set({
      email: ALICE_EMAIL,
      displayName: "Alice Dev",
      role: "developer",
      addedByUid: "spoof_uid",
      addedByEmail: OWNER_EMAIL,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Verified owner creates developer role
  await assertSucceeds(
    ownerDb.collection("teamMembers").doc("dev_alice").set({
      email: ALICE_EMAIL,
      displayName: "Alice Dev",
      role: "developer",
      addedByUid: OWNER_UID,
      addedByEmail: OWNER_EMAIL,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Owner updates role to owner
  await assertSucceeds(
    ownerDb.collection("teamMembers").doc("dev_alice").update({
      role: "owner",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice can query her own membership record, but unfiltered query fails
  await assertSucceeds(aliceDb.collection("teamMembers").where("email", "==", ALICE_EMAIL).get());
  await assertFails(aliceDb.collection("teamMembers").get());

  // Bob cannot list all team members or write to teamMembers
  await assertFails(bobDb.collection("teamMembers").get());
  await assertFails(
    bobDb.collection("teamMembers").doc("dev_bob").set({
      email: BOB_EMAIL,
      displayName: "Bob",
      role: "owner",
      addedByUid: BOB_UID,
      addedByEmail: BOB_EMAIL,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Owner can list all team members and delete
  await assertSucceeds(ownerDb.collection("teamMembers").get());
  await assertSucceeds(ownerDb.collection("teamMembers").doc("dev_alice").delete());
});

test("App announcement config: owner can write, signed-in user can get, list disabled", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: ALICE_EMAIL, email_verified: true }).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    ownerDb.collection("appConfig").doc("announcement").set({
      title: "Welcome",
      message: "Your memories are encrypted with your lock password.",
      updatedByEmail: OWNER_EMAIL,
      updatedAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("appConfig").doc("announcement").get());
  await assertFails(aliceDb.collection("appConfig").get());
  await assertFails(
    aliceDb.collection("appConfig").doc("announcement").update({
      title: "Hijacked",
      updatedAt: now,
    })
  );
});
