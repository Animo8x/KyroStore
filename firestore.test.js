const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_publisher_1";
const BOB_UID = "bob_publisher_2";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function makePublisherPayload(uid, username, now) {
  return {
    userId: uid,
    username,
    usernameLower: username.toLowerCase(),
    displayName: "Studio " + username,
    bio: "Building Android apps.",
    createdAt: now,
    updatedAt: now,
  };
}

function makeAppPayload(uid, username, pkg, now, overrides = {}) {
  return {
    publisherId: uid,
    publisherUsername: username,
    appName: "Kyro Notes",
    developerName: "Studio " + username,
    packageName: pkg,
    description: "A fast offline-first notes application for Android.",
    whatsNew: "Initial release",
    category: "PRODUCTIVITY",
    ageRating: "EVERYONE",
    iconUrl: "https://cdn.example.com/icon.png",
    screenshotUrls: ["https://cdn.example.com/s1.png"],
    apkUrl: "https://cdn.example.com/kyronotes-v1.apk",
    apkSizeBytes: 5242880,
    apkSha256: "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
    versionName: "1.0.0",
    versionCode: 1,
    minSdk: 24,
    status: "PUBLISHED",
    featured: false,
    downloadCount: 0,
    ratingSum: 0,
    ratingCount: 0,
    averageRating: 0,
    searchKeywords: ["kyro", "notes", "productivity"],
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

test("Publisher registration requires atomic username claim and isolates profiles", async () => {
  const now = new Date(Date.now() - 2000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Standalone create without username reservation fails
  await assertFails(
    aliceDb.collection("publishers").doc(ALICE_UID).set(makePublisherPayload(ALICE_UID, "AliceDev", now))
  );

  // Batch create of publisher + username succeeds
  const batch = aliceDb.batch();
  batch.set(aliceDb.collection("usernames").doc("alicedev"), {
    userId: ALICE_UID,
    usernameLower: "alicedev",
    createdAt: now,
  });
  batch.set(
    aliceDb.collection("publishers").doc(ALICE_UID),
    makePublisherPayload(ALICE_UID, "AliceDev", now)
  );
  await assertSucceeds(batch.commit());

  // Unauthenticated and other users cannot read Alice's private publisher doc or list publishers
  await assertFails(unauthDb.collection("publishers").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("publishers").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("publishers").get());

  // Bob cannot steal already-claimed username "alicedev"
  await assertFails(
    bobDb.collection("usernames").doc("alicedev").set({
      userId: BOB_UID,
      usernameLower: "alicedev",
      createdAt: now,
    })
  );
});

test("Storefront allows unauthenticated read of PUBLISHED apps, direct get for UNLISTED, blocks PRIVATE", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("apps").doc("app_pub").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.notes", now, { status: "PUBLISHED" })
    );
    await db.collection("apps").doc("app_unlisted").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.unlisted", now, { status: "UNLISTED" })
    );
    await db.collection("apps").doc("app_private").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.private", now, { status: "PRIVATE" })
    );
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Filtered storefront query succeeds (lists only PUBLISHED)
  await assertSucceeds(unauthDb.collection("apps").where("status", "==", "PUBLISHED").get());
  await assertSucceeds(unauthDb.collection("apps").doc("app_pub").get());

  // Unlisted app can be fetched directly by ID, but never listed in storefront queries
  await assertSucceeds(unauthDb.collection("apps").doc("app_unlisted").get());
  await assertFails(unauthDb.collection("apps").where("status", "==", "UNLISTED").get());

  // Private app fails for non-owners, succeeds for owner Alice
  await assertFails(unauthDb.collection("apps").doc("app_private").get());
  await assertSucceeds(aliceDb.collection("apps").doc("app_private").get());

  // Unfiltered query or unauth write fails
  await assertFails(unauthDb.collection("apps").get());
  await assertFails(
    unauthDb.collection("apps").doc("app_evil").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.evil.app", now)
    )
  );
  await assertFails(unauthDb.collection("apps").doc("app_pub").delete());
});

test("Publisher ownership, HTTPS URLs, packageName immutability, and versionCode monotonicity", async () => {
  const now = new Date(Date.now() - 5000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Register Alice as publisher
  const regBatch = aliceDb.batch();
  regBatch.set(aliceDb.collection("usernames").doc("alicedev"), {
    userId: ALICE_UID,
    usernameLower: "alicedev",
    createdAt: now,
  });
  regBatch.set(
    aliceDb.collection("publishers").doc(ALICE_UID),
    makePublisherPayload(ALICE_UID, "AliceDev", now)
  );
  await assertSucceeds(regBatch.commit());

  // Reject HTTP (insecure) APK URL
  await assertFails(
    aliceDb.collection("apps").doc("app_1").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.notes", now, {
        apkUrl: "http://insecure.example.com/app.apk",
      })
    )
  );

  // Reject ghost field or self-featured escalation
  await assertFails(
    aliceDb.collection("apps").doc("app_1").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.notes", now, {
        featured: true,
      })
    )
  );

  // Valid publish succeeds
  await assertSucceeds(
    aliceDb.collection("apps").doc("app_1").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.notes", now)
    )
  );

  // Alice can query her own apps (including unpublished)
  await assertSucceeds(aliceDb.collection("apps").where("publisherId", "==", ALICE_UID).get());

  // Bob CANNOT update or delete Alice's app
  await assertFails(
    bobDb.collection("apps").doc("app_1").update({
      appName: "Hijacked App",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(bobDb.collection("apps").doc("app_1").delete());

  // Alice CANNOT change packageName or downgrade versionCode
  await assertFails(
    aliceDb.collection("apps").doc("app_1").update({
      packageName: "com.other.pkg",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice CAN update to versionCode 2
  await assertSucceeds(
    aliceDb.collection("apps").doc("app_1").update({
      versionName: "1.1.0",
      versionCode: 2,
      apkUrl: "https://cdn.example.com/kyronotes-v2.apk",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice CANNOT downgrade back to versionCode 1
  await assertFails(
    aliceDb.collection("apps").doc("app_1").update({
      versionName: "1.0.0",
      versionCode: 1,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice CAN delete her own app
  await assertSucceeds(aliceDb.collection("apps").doc("app_1").delete());
});

test("Reviews allow 1 review per user per app and atomic rating rollup", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("apps").doc("app_1").set(
      makeAppPayload(ALICE_UID, "AliceDev", "com.alice.notes", now)
    );
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Public can read reviews
  await assertSucceeds(unauthDb.collection("apps").doc("app_1").collection("reviews").get());

  // Unauthenticated cannot write review
  await assertFails(
    unauthDb.collection("apps").doc("app_1").collection("reviews").doc(BOB_UID).set({
      appId: "app_1",
      userId: BOB_UID,
      authorName: "Bob",
      rating: 5,
      comment: "Great app!",
      versionName: "1.0.0",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob cannot tamper app ratings without writing his review
  await assertFails(
    bobDb.collection("apps").doc("app_1").update({
      ratingSum: 5,
      ratingCount: 1,
      averageRating: 5.0,
    })
  );

  // Atomic batch write of review + rating summary succeeds
  const reviewBatch = bobDb.batch();
  reviewBatch.set(bobDb.collection("apps").doc("app_1").collection("reviews").doc(BOB_UID), {
    appId: "app_1",
    userId: BOB_UID,
    authorName: "Bob",
    rating: 5,
    comment: "Clean and super fast!",
    versionName: "1.0.0",
    createdAt: now,
    updatedAt: now,
  });
  reviewBatch.update(bobDb.collection("apps").doc("app_1"), {
    ratingSum: 5,
    ratingCount: 1,
    averageRating: 5.0,
  });
  await assertSucceeds(reviewBatch.commit());

  // Bob cannot impersonate Alice's review document
  await assertFails(
    bobDb.collection("apps").doc("app_1").collection("reviews").doc(ALICE_UID).set({
      appId: "app_1",
      userId: ALICE_UID,
      authorName: "Fake Alice",
      rating: 1,
      comment: "Spam",
      versionName: "1.0.0",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Cloud app_media and chunked apk_manifests enforce owner writes and public document reads", async () => {
  const now = new Date(Date.now() - 5000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Unauthenticated cannot write app_media
  await assertFails(
    unauthDb.collection("app_media").doc("m_unauth").set({
      ownerId: ALICE_UID,
      mimeType: "image/png",
      sizeBytes: 120,
      dataBase64: "AAAA",
      createdAt: now,
    })
  );

  // Alice can upload icon media and anyone can get it by ID (but cannot list collection)
  await assertSucceeds(
    aliceDb.collection("app_media").doc("icon_1").set({
      ownerId: ALICE_UID,
      mimeType: "image/png",
      sizeBytes: 120,
      dataBase64: "iVBORw0KGgo=",
      createdAt: now,
    })
  );
  await assertSucceeds(unauthDb.collection("app_media").doc("icon_1").get());
  await assertFails(unauthDb.collection("app_media").get());

  // Bob cannot overwrite or delete Alice's media
  await assertFails(bobDb.collection("app_media").doc("icon_1").delete());

  // Alice can create apk_manifest and chunk 0
  await assertSucceeds(
    aliceDb.collection("apk_manifests").doc("apk_1").set({
      ownerId: ALICE_UID,
      fileName: "test.apk",
      sizeBytes: 2048,
      chunkCount: 1,
      chunkSizeBytes: 524288,
      sha256: "abc123",
      createdAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("apk_manifests").doc("apk_1").collection("chunks").doc("0").set({
      ownerId: ALICE_UID,
      index: 0,
      dataBase64: "UEsDBA==",
    })
  );

  // Bob cannot inject chunks into Alice's apk_manifest
  await assertFails(
    bobDb.collection("apk_manifests").doc("apk_1").collection("chunks").doc("1").set({
      ownerId: BOB_UID,
      index: 1,
      dataBase64: "UEsDBA==",
    })
  );

  // Public users can read manifest and chunk 0 by exact ID
  await assertSucceeds(unauthDb.collection("apk_manifests").doc("apk_1").get());
  await assertSucceeds(unauthDb.collection("apk_manifests").doc("apk_1").collection("chunks").doc("0").get());
});
