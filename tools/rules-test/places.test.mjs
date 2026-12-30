// What firestore.rules lets a phone do to a family place pin, checked against the Firestore emulator.
// Run from the repo root:
//   firebase emulators:exec --only firestore --project demo-mogar "npm --prefix tools/rules-test test"

import { test, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import {
  initializeTestEnvironment, assertSucceeds, assertFails,
} from "@firebase/rules-unit-testing";
import {
  doc, getDoc, setDoc, updateDoc, deleteDoc, deleteField, writeBatch, serverTimestamp, Timestamp,
} from "firebase/firestore";

const FAMILY = "ABCDEF";
let env;

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-mogar",
    firestore: { rules: readFileSync(new URL("../../firestore.rules", import.meta.url), "utf8") },
  });
});

after(async () => { await env.cleanup(); });

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, `families/${FAMILY}`), { name: "Test", createdBy: "founder" });
    await setDoc(doc(db, `families/${FAMILY}/members/founder`), { name: "Founder" });
    await setDoc(doc(db, `families/${FAMILY}/members/mamie1`), { name: "Mamie", personId: "p-mamie" });
    await setDoc(doc(db, `families/${FAMILY}/members/mamie2`), { name: "", personId: "p-mamie" });
    await setDoc(doc(db, `families/${FAMILY}/members/kai`), { name: "Kai" });
    await setDoc(doc(db, "families/OTHERS"), { name: "Others", createdBy: "stranger" });
    await setDoc(doc(db, "families/OTHERS/members/stranger"), { name: "Stranger" });
  });
});

const as = (uid) => env.authenticatedContext(uid).firestore();
const placeRef = (db, id = "home") => doc(db, `families/${FAMILY}/places/${id}`);

const validPlace = (overrides = {}) => ({
  name: "Home",
  lat: 14.5995,
  lng: 120.9842,
  radiusMeters: Math.trunc(100),
  icon: "home",
  color: "#1F2430",
  notify: true,
  createdByUid: "mamie1",
  createdByPersonId: "p-mamie",
  createdByName: "Mamie",
  createdAt: serverTimestamp(),
  updatedAt: serverTimestamp(),
  ...overrides,
});

const seedPlace = (id, data) => env.withSecurityRulesDisabled((ctx) =>
  setDoc(doc(ctx.firestore(), `families/${FAMILY}/places/${id}`), {
    ...validPlace(),
    createdAt: Timestamp.fromMillis(1_700_000_000_000),
    updatedAt: Timestamp.fromMillis(1_700_000_000_000),
    ...data,
  }));

test("family members can read places; outsiders and signed-out callers are refused", async () => {
  await seedPlace("home", {});
  await assertSucceeds(getDoc(placeRef(as("kai"))));
  await assertSucceeds(getDoc(placeRef(as("founder"))));
  await assertFails(getDoc(placeRef(as("stranger"))));
  await assertFails(getDoc(placeRef(env.unauthenticatedContext().firestore())));
});

test("a member can create a valid place", async () => {
  await assertSucceeds(setDoc(placeRef(as("mamie1"), "min"), validPlace({ radiusMeters: Math.trunc(15) })));
  await assertSucceeds(setDoc(placeRef(as("mamie1"), "max"), validPlace({ radiusMeters: Math.trunc(300) })));
});

test("invalid place creates are refused (name, radius, owner, timestamps)", async () => {
  await assertFails(setDoc(placeRef(as("mamie1"), "p1"), validPlace({ name: "" })));
  await assertFails(setDoc(placeRef(as("mamie1"), "p2"), validPlace({ name: "A".repeat(21) })));
  await assertFails(setDoc(placeRef(as("mamie1"), "p3"), validPlace({ radiusMeters: Math.trunc(14) })));
  await assertFails(setDoc(placeRef(as("mamie1"), "p4"), validPlace({ radiusMeters: Math.trunc(301) })));
  await assertFails(setDoc(placeRef(as("mamie1"), "p5"), validPlace({ createdByUid: "kai" })));
  await assertFails(setDoc(placeRef(as("mamie1"), "p6"), validPlace({
    createdAt: Timestamp.fromMillis(1_700_000_000_000),
  })));
});

test("maker can update and delete their own place, but cannot hand it to an unrelated member", async () => {
  await seedPlace("home", {});
  await assertSucceeds(updateDoc(placeRef(as("mamie1")), {
    name: "Main Home",
    radiusMeters: Math.trunc(150),
    updatedAt: serverTimestamp(),
  }));
  await assertFails(updateDoc(placeRef(as("mamie1")), {
    createdByUid: "kai",
    updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(deleteDoc(placeRef(as("mamie1"))));
});

test("another member, including the family creator, cannot update or delete a live member's place", async () => {
  await seedPlace("home", {});
  await assertFails(updateDoc(placeRef(as("kai")), { name: "Hijacked", updatedAt: serverTimestamp() }));
  await assertFails(deleteDoc(placeRef(as("kai"))));
  await assertFails(updateDoc(placeRef(as("founder")), { name: "Founder Edit", updatedAt: serverTimestamp() }));
  await assertFails(deleteDoc(placeRef(as("founder"))));
});

test("a paired phone sharing personId can edit, hand over, and delete (before or after pairing)", async () => {
  // Place saved with createdByPersonId already set
  await seedPlace("after-pair", { createdByUid: "mamie1", createdByPersonId: "p-mamie" });
  await assertSucceeds(updateDoc(placeRef(as("mamie2"), "after-pair"), {
    name: "Mom Home",
    createdByUid: "mamie2",
    updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(deleteDoc(placeRef(as("mamie1"), "after-pair")));

  // Place created before pairing (no createdByPersonId saved on the place doc)
  await seedPlace("before-pair", { createdByUid: "mamie1", createdByPersonId: null });
  await assertSucceeds(updateDoc(placeRef(as("mamie2"), "before-pair"), {
    name: "Old Pin",
    updatedAt: serverTimestamp(),
  }));
  await assertSucceeds(deleteDoc(placeRef(as("mamie2"), "before-pair")));
});

test("an unpaired phone loses edit and delete rights on its old partner's place", async () => {
  await seedPlace("home", { createdByUid: "mamie1", createdByPersonId: "p-mamie" });
  await env.withSecurityRulesDisabled((ctx) =>
    updateDoc(doc(ctx.firestore(), `families/${FAMILY}/members/mamie2`), {
      personId: deleteField(),
    }));
  await assertFails(updateDoc(placeRef(as("mamie2")), { name: "Nope", updatedAt: serverTimestamp() }));
  await assertFails(deleteDoc(placeRef(as("mamie2"))));
});

test("remaining members can delete leftover places once the maker leaves or is removed", async () => {
  await seedPlace("home", { createdByUid: "mamie1", createdByPersonId: "p-mamie" });
  // While maker is still in the family, refused
  await assertFails(deleteDoc(placeRef(as("kai"))));

  // After maker leaves (member doc deleted)
  await env.withSecurityRulesDisabled((ctx) =>
    deleteDoc(doc(ctx.firestore(), `families/${FAMILY}/members/mamie1`)));
  await assertSucceeds(deleteDoc(placeRef(as("kai"))));

  // Same-batch removal by creator
  await seedPlace("kai-pin", { createdByUid: "kai", createdByPersonId: null });
  const founderDb = as("founder");
  const batch = writeBatch(founderDb);
  batch.delete(doc(founderDb, `families/${FAMILY}/members/kai`));
  batch.delete(placeRef(founderDb, "kai-pin"));
  await assertSucceeds(batch.commit());
});
