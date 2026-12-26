// What firestore.rules lets a phone do to a member record, checked against the Firestore emulator.
// Written for the expired-record clearing (0.16.0, M's calls 2026-12-08): the failure that matters
// is a real member's record deleted, so most of this is about what must be refused.
//
// Run from the repo root (the emulator needs Java 21; Android Studio's jbr will do):
//   firebase emulators:exec --only firestore --project demo-mogar "npm --prefix tools/rules-test test"
// A demo- project never touches the real one.

import { test, before, after, beforeEach } from "node:test";
import { readFileSync } from "node:fs";
import {
  initializeTestEnvironment, assertSucceeds, assertFails,
} from "@firebase/rules-unit-testing";
import {
  doc, getDoc, setDoc, updateDoc, deleteDoc, runTransaction, serverTimestamp, Timestamp,
} from "firebase/firestore";

const FAMILY = "ABCDEF";
const DAY = 24 * 60 * 60 * 1000;
const daysAgo = (n) => Timestamp.fromMillis(Date.now() - n * DAY);

let env;

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-mogar",
    firestore: { rules: readFileSync(new URL("../../firestore.rules", import.meta.url), "utf8") },
  });
});

after(async () => { await env.cleanup(); });

// A family with three members: me (live), "gone" (whose seenAt is set per test), and a phone on an
// old app version that has never written seenAt. Seeded with the rules off, as the admin key would.
// None of them made the family: its creator may remove anyone, which codes.test.mjs covers.
beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, `families/${FAMILY}`), { name: "Test", createdBy: "founder" });
    await setDoc(doc(db, `families/${FAMILY}/members/me`), { name: "Me", seenAt: daysAgo(0) });
    await setDoc(doc(db, `families/${FAMILY}/members/old`), { name: "Old app", updatedAt: daysAgo(60) });
    await setDoc(doc(db, "families/OTHERS"), { name: "Others", createdBy: "stranger" });
    await setDoc(doc(db, "families/OTHERS/members/stranger"), { name: "Stranger", seenAt: daysAgo(0) });
  });
});

const seedGone = (seenAt) => env.withSecurityRulesDisabled((ctx) =>
  setDoc(doc(ctx.firestore(), `families/${FAMILY}/members/gone`), { name: "Gone", seenAt }));

const as = (uid) => env.authenticatedContext(uid).firestore();
const gone = (db) => doc(db, `families/${FAMILY}/members/gone`);

// Deleting someone else's record

test("a member may clear another member's record 15 days after its last check-in", async () => {
  await seedGone(daysAgo(15));
  await assertSucceeds(deleteDoc(gone(as("me"))));
});

test("a record 13 days after its last check-in is refused", async () => {
  await seedGone(daysAgo(13));
  await assertFails(deleteDoc(gone(as("me"))));
});

test("a record with no seenAt (an older app) is refused, however old", async () => {
  await assertFails(deleteDoc(doc(as("me"), `families/${FAMILY}/members/old`)));
});

test("a phone outside the family is refused, even on an expired record", async () => {
  await seedGone(daysAgo(30));
  await assertFails(deleteDoc(gone(as("stranger"))));
});

test("a signed-out phone is refused", async () => {
  await seedGone(daysAgo(30));
  await assertFails(deleteDoc(gone(env.unauthenticatedContext().firestore())));
});

test("deleting your own record (Leave) still works, whatever its seenAt", async () => {
  await assertSucceeds(deleteDoc(doc(as("me"), `families/${FAMILY}/members/me`)));
});

// Writing seenAt

test("a write stamped with the server's time passes", async () => {
  await assertSucceeds(setDoc(doc(as("me"), `families/${FAMILY}/members/me`),
    { sharing: true, seenAt: serverTimestamp() }, { merge: true }));
});

test("a faked seenAt in the past is refused (a member made to look expired)", async () => {
  await assertFails(setDoc(doc(as("me"), `families/${FAMILY}/members/me`),
    { seenAt: daysAgo(20) }, { merge: true }));
});

test("a faked seenAt in the future is refused (a record made to look fresh)", async () => {
  await assertFails(setDoc(doc(as("me"), `families/${FAMILY}/members/me`),
    { seenAt: daysAgo(-30) }, { merge: true }));
});

test("a first write (join) stamped with the server's time passes", async () => {
  await assertSucceeds(setDoc(doc(as("newcomer"), `families/${FAMILY}/members/newcomer`),
    { name: "New", sharing: true, seenAt: serverTimestamp() }));
});

test("writing another member's record is still refused", async () => {
  await seedGone(daysAgo(30));
  await assertFails(setDoc(gone(as("me")), { seenAt: serverTimestamp() }, { merge: true }));
});

// Phones still on 0.15.3 or older, which never write seenAt, must keep working unchanged

test("an older app's location write, with no seenAt, passes", async () => {
  await assertSucceeds(setDoc(doc(as("old"), `families/${FAMILY}/members/old`),
    { lat: 14.6, lng: 121.0, sharing: true, updatedAt: serverTimestamp() }, { merge: true }));
});

test("an older app's write to a record that has a seenAt, leaving it alone, passes", async () => {
  await assertSucceeds(updateDoc(doc(as("me"), `families/${FAMILY}/members/me`), { name: "Renamed" }));
});

test("an older app's first write (join), with no seenAt, passes", async () => {
  await assertSucceeds(setDoc(doc(as("newcomer"), `families/${FAMILY}/members/newcomer`),
    { name: "New", sharing: true }));
});

// Handing the family on. "founder" made this one and has no record: cleared, 14 days after uninstalling

const family = (db) => doc(db, `families/${FAMILY}`);
const seedFounder = () => env.withSecurityRulesDisabled((ctx) =>
  setDoc(doc(ctx.firestore(), `families/${FAMILY}/members/founder`), { name: "Founder", seenAt: daysAgo(13) }));

test("once the creator's record is gone, a member may take the family over", async () => {
  await assertSucceeds(updateDoc(family(as("me")), { createdBy: "me" }));
});

test("or hand it to another member", async () => {
  await assertSucceeds(updateDoc(family(as("me")), { createdBy: "old" }));
});

test("exactly as the app does it: look again, then hand it on", async () => {
  const db = as("me");
  await assertSucceeds(runTransaction(db, async (change) => {
    const now = await change.get(family(db));
    const founder = await change.get(doc(db, `families/${FAMILY}/members/founder`));
    if (now.data().createdBy === "founder" && !founder.exists()) change.update(family(db), { createdBy: "me" });
  }));
  await assertSucceeds(updateDoc(family(db), { name: "Renamed by its new creator" }));
});

test("not while the creator still has a record, however old", async () => {
  await seedFounder();
  await assertFails(updateDoc(family(as("me")), { createdBy: "me" }));
});

test("not to someone who isn't in the family", async () => {
  await assertFails(updateDoc(family(as("me")), { createdBy: "stranger" }));
});

test("not by someone who isn't in the family", async () => {
  await assertFails(updateDoc(family(as("stranger")), { createdBy: "me" }));
  await assertFails(updateDoc(family(as("stranger")), { createdBy: "stranger" }));
});

test("and nothing else about the family with it", async () => {
  await assertFails(updateDoc(family(as("me")), { createdBy: "me", name: "Mine now" }));
  await assertFails(updateDoc(family(as("me")), { name: "Mine now" }));
});

test("a creator leaving hands the family on and goes in one write", async () => {
  await seedFounder();
  const db = as("founder");
  await assertSucceeds(runTransaction(db, async (change) => {
    await change.get(family(db));
    change.update(family(db), { createdBy: "me" });
    change.delete(doc(db, `families/${FAMILY}/members/founder`));
  }));
  await assertSucceeds(getDoc(doc(as("me"), `families/${FAMILY}/members/me`)));
});
