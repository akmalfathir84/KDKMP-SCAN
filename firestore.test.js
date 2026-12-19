const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_admin_01";
const BOB_UID = "bob_admin_02";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read or write scan_records or profile", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("scan_records").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("scan_records")
      .doc("rec_1")
      .set({
        userId: ALICE_UID,
        docType: "KTP",
        noKk: "",
        nik: "3201010101900001",
        nama: "Budi Santoso",
        source: "KAMERA",
        sheetSynced: false,
        createdAt: new Date(Date.now() - 1000),
        updatedAt: new Date(Date.now() - 1000),
      })
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("profile")
      .doc("settings")
      .get()
  );
});

test("Owner can create, read, list, update, and delete scan_records matching Kotlin payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const recRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("scan_records")
    .doc("rec_001");

  await assertSucceeds(
    recRef.set({
      userId: ALICE_UID,
      docType: "KTP",
      noKk: "3201010101900002",
      nik: "3201010101900001",
      nama: "Siti Aminah",
      source: "KAMERA",
      sheetSynced: false,
      notes: "Terverifikasi",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(recRef.get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("scan_records").get()
  );

  // Mark synced to Google Sheets (partial update preserving createdAt & userId)
  await assertSucceeds(
    recRef.update({
      sheetSynced: true,
      sheetSyncedAt: new Date(Date.now() - 2000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Edit record data
  await assertSucceeds(
    recRef.update({
      docType: "KK",
      nama: "Siti Aminah Wijaya",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(recRef.delete());
});

test("Rejects ghost fields (e.g. photoUrl / id), immutable mutation, and invalid payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const col = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("scan_records");

  // Rejects photoUrl ghost field (privacy rule: never store photos!)
  await assertFails(
    col.doc("rec_photo").set({
      userId: ALICE_UID,
      docType: "KTP",
      noKk: "",
      nik: "3201010101900001",
      nama: "Budi",
      source: "KAMERA",
      sheetSynced: false,
      photoUrl: "https://example.com/ktp.jpg",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Rejects @DocumentId 'id' inside document body
  await assertFails(
    col.doc("rec_with_id").set({
      id: "rec_with_id",
      userId: ALICE_UID,
      docType: "KTP",
      noKk: "",
      nik: "3201010101900001",
      nama: "Budi",
      source: "KAMERA",
      sheetSynced: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Rejects empty nik AND empty noKk
  await assertFails(
    col.doc("rec_empty_ids").set({
      userId: ALICE_UID,
      docType: "KTP",
      noKk: "",
      nik: "",
      nama: "Budi",
      source: "KAMERA",
      sheetSynced: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Rejects future timestamp
  await assertFails(
    col.doc("rec_future").set({
      userId: ALICE_UID,
      docType: "KTP",
      noKk: "",
      nik: "3201010101900001",
      nama: "Budi",
      source: "KAMERA",
      sheetSynced: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: now,
    })
  );

  // Seed valid record and reject immutable createdAt mutation
  await assertSucceeds(
    col.doc("rec_immut").set({
      userId: ALICE_UID,
      docType: "KTP",
      noKk: "",
      nik: "3201010101900001",
      nama: "Budi",
      source: "GALERI",
      sheetSynced: false,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    col.doc("rec_immut").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's data", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("scan_records")
      .doc("alice_rec")
      .set({
        userId: ALICE_UID,
        docType: "KK",
        noKk: "3201010101900099",
        nik: "3201010101900001",
        nama: "Andi Pratama",
        source: "KAMERA",
        sheetSynced: true,
        sheetSyncedAt: new Date(Date.now() - 5000),
        createdAt: new Date(Date.now() - 10000),
        updatedAt: new Date(Date.now() - 5000),
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("scan_records")
      .doc("alice_rec")
      .get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("scan_records").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("scan_records")
      .doc("alice_rec")
      .update({ nama: "Diserang", updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("scan_records")
      .doc("alice_rec")
      .delete()
  );
});

test("Profile settings allow owner read/write on docId='settings' only and forbid list", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);
  const settingsRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("profile")
    .doc("settings");

  await assertSucceeds(
    settingsRef.set({
      userId: ALICE_UID,
      adminDisplayName: "Admin RT 05",
      spreadsheetName: "Data Warga 2026",
      spreadsheetUrl: "https://docs.google.com/spreadsheets/d/abc123",
      webhookUrl: "https://script.google.com/macros/s/demo/exec",
      autoSyncEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(settingsRef.get());
  await assertSucceeds(
    settingsRef.update({
      spreadsheetName: "Data Warga Baru",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("profile").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("profile")
      .doc("other_doc")
      .set({
        userId: ALICE_UID,
        adminDisplayName: "X",
        spreadsheetName: "",
        spreadsheetUrl: "",
        webhookUrl: "",
        autoSyncEnabled: false,
        createdAt: now,
        updatedAt: now,
      })
  );
});
