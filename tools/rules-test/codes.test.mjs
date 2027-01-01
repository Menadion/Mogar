// What firestore.rules allows around the family code: joining with it, changing it, and removing
// someone (M's calls, 2026-12-24). The failure that matters is a removed person getting back in
// without the new code, so most of this is a removed phone trying every way it has.
//
// The family lives at its first code for good (its address). Once the code has been changed, the
// current one is in families/{family}/private/joinCode, and codes/{code} says whose it is.
//
// Run from the repo root, with members.test.mjs (see there).

import { test, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import {
  initializeTestEnvironment, assertSucceeds, assertFails,
} from "@firebase/rules-unit-testing";
import {
  collection, doc, getDoc, getDocs, setDoc, updateDoc, deleteDoc, writeBatch,
  serverTimestamp, Timestamp,
} from "firebase/firestore";

const HOME = "ABCDEF"; // the family's address, which was also its first code
const NEXT = "GHJKLM";
const THIRD = "NPQRST";
const OTHERS = "UVWXYZ"; // someone else's family, never changed its code

let env;

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-mogar",
    firestore: { rules: readFileSync(new URL("../../firestore.rules", import.meta.url), "utf8") },
  });
});

after(async () => { await env.cleanup(); });

const admin = (work) => env.withSecurityRulesDisabled((ctx) => work(ctx.firestore()));
const as = (uid) => env.authenticatedContext(uid).firestore();
const member = (db, uid, family = HOME) => doc(db, `families/${family}/members/${uid}`);
const secret = (db, family = HOME) => doc(db, `families/${family}/private/joinCode`);
const live = (name, more = {}) => ({ name, sharing: true, seenAt: Timestamp.now(), ...more });

// Mum made the family; Dad and Pest are in it. Pest is the one who gets removed.
beforeEach(async () => {
  await env.clearFirestore();
  await admin(async (db) => {
    await setDoc(doc(db, `families/${HOME}`), { name: "Test", createdBy: "mum" });
    await setDoc(member(db, "mum"), live("Mum"));
    await setDoc(member(db, "dad"), live("Dad"));
    await setDoc(member(db, "pest"), live("Pest", { personId: "p-pest" }));
    await setDoc(doc(db, `families/${OTHERS}`), { name: "Others", createdBy: "stranger" });
    await setDoc(member(db, "stranger", OTHERS), live("Stranger"));
  });
});

// The writes the app makes, in one batch: the new code, its lookup, the old lookup gone, and the
// records of whoever is being removed.
const change = (db, to, { from = null, remove = [], family = HOME } = {}) => {
  const batch = writeBatch(db);
  for (const uid of remove) batch.delete(member(db, uid, family));
  batch.set(secret(db, family), { code: to, changedAt: serverTimestamp() });
  batch.set(doc(db, `codes/${to}`), { family });
  if (from) batch.delete(doc(db, `codes/${from}`));
  return batch.commit();
};

// A whole record, as joining or writing back an expired one makes it.
const whole = (name, more = {}) => ({
  name, sharing: true, joinedAt: serverTimestamp(), seenAt: serverTimestamp(), ...more,
});

// Changing the code

test("the creator may change the code without removing anyone", async () => {
  await assertSucceeds(change(as("mum"), NEXT));
});

test("the creator may change it again, and the last code's lookup goes", async () => {
  await change(as("mum"), NEXT);
  await assertSucceeds(change(as("mum"), THIRD, { from: NEXT }));
});

test("another member may not change the code", async () => {
  await assertFails(change(as("dad"), NEXT));
});

test("a stranger may not change the code, nor another family's creator", async () => {
  await assertFails(change(as("nobody"), NEXT));
  await assertFails(change(as("stranger"), NEXT));
});

test("a code that is another family's address is refused (it would send their joiners here)", async () => {
  await assertFails(change(as("mum"), OTHERS));
});

test("a code in use by another family is refused", async () => {
  await change(as("stranger"), NEXT, { family: OTHERS });
  await assertFails(change(as("mum"), NEXT));
});

test("a lookup on its own, or a code on its own, is refused", async () => {
  await assertFails(setDoc(doc(as("mum"), `codes/${NEXT}`), { family: HOME }));
  await assertFails(setDoc(secret(as("mum")), { code: NEXT, changedAt: serverTimestamp() }));
});

test("only the creator writes the code or its lookup, even where the other half is already there", async () => {
  await change(as("mum"), NEXT);
  await assertFails(setDoc(secret(as("dad")), { code: NEXT, changedAt: serverTimestamp() }));
  await admin((db) => deleteDoc(doc(db, `codes/${NEXT}`)));
  await assertFails(setDoc(doc(as("dad"), `codes/${NEXT}`), { family: HOME }));
  await assertSucceeds(setDoc(doc(as("mum"), `codes/${NEXT}`), { family: HOME }));
});

test("a code that is not six of the code letters is refused", async () => {
  for (const bad of ["GHJKL", "GHJKLMN", "ghjklm", "GHJKL1", "GHJKLO"]) {
    await assertFails(change(as("mum"), bad));
  }
});

test("a new family may not be made on a code in use", async () => {
  await change(as("mum"), NEXT);
  await assertFails(setDoc(doc(as("nobody"), `families/${NEXT}`), { name: "Trap", createdBy: "nobody" }));
});

// Reading the code

test("members may read the current code, a phone outside may not", async () => {
  await change(as("mum"), NEXT);
  await assertSucceeds(getDoc(secret(as("dad"))));
  await assertFails(getDoc(secret(as("nobody"))));
});

test("a member may read that no change has happened yet", async () => {
  await assertSucceeds(getDoc(secret(as("dad"))));
});

test("a typed code can be looked up, the codes can never be listed", async () => {
  await change(as("mum"), NEXT);
  await assertSucceeds(getDoc(doc(as("nobody"), `codes/${NEXT}`)));
  await assertFails(getDocs(collection(as("nobody"), "codes")));
  await assertFails(getDocs(collection(as("mum"), "codes")));
});

// Joining

test("before any change, joining works as it always has, with no code in the record", async () => {
  await assertSucceeds(setDoc(member(as("aunt"), "aunt"), whole("Aunt")));
});

test("after a change, the new code gets in", async () => {
  await change(as("mum"), NEXT);
  await assertSucceeds(setDoc(member(as("aunt"), "aunt"), whole("Aunt", { joinCode: NEXT })));
});

test("after a change, no code and the old code are both refused", async () => {
  await change(as("mum"), NEXT);
  await assertFails(setDoc(member(as("aunt"), "aunt"), whole("Aunt")));
  await assertFails(setDoc(member(as("aunt"), "aunt"), whole("Aunt", { joinCode: HOME })));
});

test("after a second change, the code in between is refused too", async () => {
  await change(as("mum"), NEXT);
  await change(as("mum"), THIRD, { from: NEXT });
  await assertFails(setDoc(member(as("aunt"), "aunt"), whole("Aunt", { joinCode: NEXT })));
  await assertSucceeds(setDoc(member(as("aunt"), "aunt"), whole("Aunt", { joinCode: THIRD })));
});

// Phones not updated, which know nothing of any of this

test("an older app already in the family keeps sharing after a change", async () => {
  await change(as("mum"), NEXT);
  await assertSucceeds(setDoc(member(as("dad"), "dad"),
    { name: "Dad", lat: 14.6, lng: 121.0, sharing: true, seenAt: serverTimestamp() }, { merge: true }));
});

test("an older app may still leave after a change", async () => {
  await change(as("mum"), NEXT);
  await assertSucceeds(deleteDoc(member(as("dad"), "dad")));
});

// Removing

test("the creator may remove someone and change the code in one go", async () => {
  await assertSucceeds(change(as("mum"), NEXT, { remove: ["pest"] }));
});

test("another member may not remove anyone still checking in", async () => {
  await assertFails(deleteDoc(member(as("dad"), "pest")));
  await assertFails(deleteDoc(member(as("pest"), "mum")));
});

test("another family's creator may not remove anyone here", async () => {
  await assertFails(deleteDoc(member(as("stranger"), "pest")));
});

test("a removed phone cannot put itself back: whole, thin, or with the old code", async () => {
  await change(as("mum"), NEXT, { remove: ["pest"] });
  const me = member(as("pest"), "pest");
  await assertFails(setDoc(me, whole("Pest")));
  await assertFails(setDoc(me, whole("Pest", { joinCode: HOME })));
  await assertFails(setDoc(me, { lat: 14.6, seenAt: serverTimestamp() }, { merge: true }));
});

test("a removed phone can no longer read the members or the new code", async () => {
  await change(as("mum"), NEXT, { remove: ["pest"] });
  const db = as("pest");
  await assertFails(getDocs(collection(db, `families/${HOME}/members`)));
  await assertFails(getDoc(member(db, "mum")));
  await assertFails(getDoc(secret(db)));
});

test("a removed person who is given the new code may join again", async () => {
  await change(as("mum"), NEXT, { remove: ["pest"] });
  await assertSucceeds(setDoc(member(as("pest"), "pest"), whole("Pest", { joinCode: NEXT })));
});

// Pairing, the other door into a family

const pair = (createdByUid, more = {}) => ({
  personId: `p-${createdByUid}`, familyCode: HOME, createdByUid,
  createdAt: Timestamp.now(), consumedAt: null, consumedByUid: null, ...more,
});
const seedPair = (id, fields) => admin((db) => setDoc(doc(db, `pairs/${id}`), fields));

// What the app does now: use the code up and join, in one batch.
const redeem = (db, uid, id, family = HOME) => {
  const batch = writeBatch(db);
  batch.update(doc(db, `pairs/${id}`), { consumedAt: serverTimestamp(), consumedByUid: uid });
  batch.set(member(db, uid, family), whole("", { personId: "p-dad", joinPair: id }));
  return batch.commit();
};

test("a second phone may join by a pairing code after a change", async () => {
  await change(as("mum"), NEXT);
  await seedPair("PAIRAA", pair("dad"));
  await assertSucceeds(redeem(as("tablet"), "tablet", "PAIRAA"));
});

test("an older app's pairing, in two writes, still works in a family that never changed its code", async () => {
  await seedPair("PAIRAA", pair("dad"));
  const db = as("tablet");
  await assertSucceeds(updateDoc(doc(db, "pairs/PAIRAA"), { consumedAt: serverTimestamp(), consumedByUid: "tablet" }));
  await assertSucceeds(setDoc(member(db, "tablet"), whole("", { personId: "p-dad" })));
});

test("a pairing code made by someone since removed lets nobody in", async () => {
  await seedPair("PAIRAA", pair("pest"));
  await change(as("mum"), NEXT, { remove: ["pest"] });
  await assertFails(redeem(as("pest"), "pest", "PAIRAA"));
  await assertFails(redeem(as("burner"), "burner", "PAIRAA"));
});

test("a removed phone may not use again the pairing code it once came in by", async () => {
  await seedPair("PAIRAA", pair("dad", { consumedAt: Timestamp.now(), consumedByUid: "pest" }));
  await change(as("mum"), NEXT, { remove: ["pest"] });
  await assertFails(setDoc(member(as("pest"), "pest"), whole("", { joinPair: "PAIRAA" })));
  await assertFails(redeem(as("pest"), "pest", "PAIRAA"));
});

test("a removed phone may not make a new pairing code", async () => {
  await change(as("mum"), NEXT, { remove: ["pest"] });
  await assertFails(setDoc(doc(as("pest"), "pairs/PAIRAA"), pair("pest")));
});

// Dad is in both, so only the family named on the code can tell them apart.
test("a pairing code for one family does not open another", async () => {
  await admin((db) => setDoc(member(db, "dad", OTHERS), live("Dad")));
  await seedPair("PAIRAA", pair("dad", { familyCode: OTHERS }));
  await change(as("mum"), NEXT);
  await assertFails(redeem(as("tablet"), "tablet", "PAIRAA"));
});

test("an unused pairing code named in the record, but not used up, is refused", async () => {
  await seedPair("PAIRAA", pair("dad"));
  await change(as("mum"), NEXT);
  await assertFails(setDoc(member(as("tablet"), "tablet"), whole("", { joinPair: "PAIRAA" })));
});

test("a pairing code created 9 minutes ago still redeems", async () => {
  await seedPair("PAIRAA", pair("dad", { createdAt: Timestamp.fromMillis(Date.now() - 9 * 60_000) }));
  await change(as("mum"), NEXT);
  await assertSucceeds(redeem(as("tablet"), "tablet", "PAIRAA"));
});

test("a pairing code created 11 minutes ago is refused for joining and linking", async () => {
  await seedPair("PAIRAA", pair("dad", { createdAt: Timestamp.fromMillis(Date.now() - 11 * 60_000) }));
  await change(as("mum"), NEXT);
  await assertFails(redeem(as("tablet"), "tablet", "PAIRAA"));
  await assertFails(updateDoc(doc(as("mum"), "pairs/PAIRAA"), { consumedAt: serverTimestamp(), consumedByUid: "mum" }));
});

test("creating a pairing code with a forged createdAt is refused", async () => {
  await assertFails(setDoc(doc(as("dad"), "pairs/PAIRAA"), pair("dad", {
    createdAt: Timestamp.fromMillis(Date.now() + 600_000),
  })));
});

// The last one out

test("the last one out takes the family, its code and the lookup along", async () => {
  await change(as("mum"), NEXT, { remove: ["pest", "dad"] });
  const db = as("mum");
  await assertSucceeds(deleteDoc(member(db, "mum")));
  const batch = writeBatch(db);
  batch.delete(secret(db));
  batch.delete(doc(db, `codes/${NEXT}`));
  batch.delete(doc(db, `families/${HOME}`));
  await assertSucceeds(batch.commit());
});

test("the changed code may not be dropped while the family stays (the first code would open again)", async () => {
  await change(as("mum"), NEXT);
  await assertFails(deleteDoc(secret(as("mum"))));
});
