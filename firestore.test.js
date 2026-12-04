const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProjectPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    title: "Namaste Greeting",
    scriptText: "Namaste dosto! Aaj hum ek naya AI talking video bana rahe hain.",
    languageTag: "hi-IN",
    mood: "Energetic",
    voicePitch: 1.0,
    voiceSpeed: 1.0,
    mouthX: 0.5,
    mouthY: 0.56,
    mouthWidth: 0.16,
    headTiltScale: 1.0,
    captionStyle: "Neon",
    frameStyle: "Cinema",
    photoLabel: "Studio Portrait",
    durationSec: 4.5,
    exportedVideo: false,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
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

test("Unauthenticated user cannot read or write profiles or projects", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("projects").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .set(validProjectPayload(ALICE_UID))
  );
});

test("Authenticated owner can create, update, list, and delete their talking photo project", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const projectRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("projects")
    .doc("proj_1");

  await assertSucceeds(
    projectRef.set(
      validProjectPayload(ALICE_UID, {
        promoTemplate: "WholesaleOffer",
        videoAspect: "Reels916",
        bgmStyle: "Corporate",
        businessName: "Balaji Distributors",
        offerBadge: "15% MARGIN",
        contactPhone: "+91 9876543210",
      })
    )
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").get()
  );

  await assertSucceeds(
    projectRef.update({
      title: "Updated Greeting",
      offerBadge: "20% OFF",
      exportedVideo: true,
      localVideoFile: "proj_1.mp4",
      durationSec: 5.2,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(projectRef.delete());
});

test("Cross-user isolation blocks Bob from reading or modifying Alice projects", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_alice")
      .set(validProjectPayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("projects").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_alice")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_alice")
      .update({
        title: "Hijacked",
        updatedAt: new Date(Date.now() - 500),
      })
  );
});

test("Rejects @DocumentId id field, immutable createdAt mutation, invalid enum, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const projectsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("projects");

  // Rejects 'id' field in payload
  await assertFails(
    projectsCol.doc("proj_bad_id").set(
      validProjectPayload(ALICE_UID, { id: "proj_bad_id" })
    )
  );

  // Rejects invalid mood
  await assertFails(
    projectsCol.doc("proj_bad_mood").set(
      validProjectPayload(ALICE_UID, { mood: "InvalidMood" })
    )
  );

  // Rejects future timestamp
  await assertFails(
    projectsCol.doc("proj_future_ts").set(
      validProjectPayload(ALICE_UID, {
        createdAt: new Date(Date.now() + 60000),
      })
    )
  );

  // Rejects createdAt mutation on update
  await assertSucceeds(
    projectsCol.doc("proj_ok").set(validProjectPayload(ALICE_UID))
  );
  await assertFails(
    projectsCol.doc("proj_ok").update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );
});

test("User profile create, partial update, and cross-user denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      preferredLanguage: "hi-IN",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      preferredLanguage: "en-IN",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());
});
