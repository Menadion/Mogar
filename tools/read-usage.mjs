// Prints how many location updates each family sends a day, to choose a free allowance from.
//
//   node tools/read-usage.mjs
//
// Asks Firestore, through a select mask, for only one field of every member document: "usage",
// the phone's own count for its last 14 days (see Usage.kt, which writes the format read here).
// No name, lat or lng is ever named, so none of them leaves the server. A day runs from midnight
// to midnight Pacific, the same as Firestore's free limit. Same admin key as tools/read-feedback.mjs.
//
// A phone that leaves its family takes its count with it, and one on a Mogar older than the count
// reports nothing, so read a family's number together with how many of its phones are counting.

import { createSign } from "node:crypto";
import { readdirSync, readFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

const KEYS = join(homedir(), ".keys");

const keyFile = readdirSync(KEYS).find((f) => /firebase-adminsdk.*\.json$/.test(f));
if (!keyFile) {
  console.error(`No Firebase admin key in ${KEYS}.`);
  process.exit(1);
}
const key = JSON.parse(readFileSync(join(KEYS, keyFile), "utf8"));

async function token() {
  const now = Math.floor(Date.now() / 1000);
  const part = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
  const unsigned = part({ alg: "RS256", typ: "JWT" }) + "." + part({
    iss: key.client_email,
    scope: "https://www.googleapis.com/auth/datastore",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 600,
  });
  const signature = createSign("RSA-SHA256").update(unsigned).sign(key.private_key, "base64url");
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: `${unsigned}.${signature}`,
    }),
  });
  if (!res.ok) throw new Error(`Login failed: ${res.status} ${await res.text()}`);
  return (await res.json()).access_token;
}

// "v1:20261230,288,0;20261231,640,410" to [day, sent, from the open map]. Null when unreadable.
function readDays(raw) {
  if (!raw?.startsWith("v1:")) return null;
  const days = raw.slice(3).split(";").map((d) => d.split(","));
  return days.every((d) => d.length === 3 && d.every((n) => /^\d+$/.test(n)))
    ? days.map(([day, sent, map]) => [day, Number(sent), Number(map)])
    : null;
}

const today = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Los_Angeles" })
  .format(new Date()).replaceAll("-", "");

function print(title, days) {
  console.log(`\n${title}`);
  for (const [day, { sent, map }] of [...days].sort()) {
    const date = `${day.slice(0, 4)}-${day.slice(4, 6)}-${day.slice(6)}`;
    console.log(`  ${date}  ${String(sent).padStart(6)} updates, ${map} from open maps${day === today ? "  (so far today)" : ""}`);
  }
  const full = [...days].filter(([day]) => day !== today).map(([, d]) => d.sent);
  if (full.length > 0) {
    const average = Math.round(full.reduce((a, b) => a + b, 0) / full.length);
    console.log(`  finished days with sharing: ${full.length}, average ${average}, highest ${Math.max(...full)}`);
  }
}

const res = await fetch(
  `https://firestore.googleapis.com/v1/projects/${key.project_id}/databases/(default)/documents:runQuery`,
  {
    method: "POST",
    headers: { Authorization: `Bearer ${await token()}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: "members", allDescendants: true }],
        select: { fields: [{ fieldPath: "usage" }] },
      },
    }),
  },
);
if (!res.ok) throw new Error(`Reading members failed: ${res.status} ${await res.text()}`);

const families = new Map();
const everyone = new Map();
for (const row of (await res.json()).filter((r) => r.document)) {
  const address = row.document.name.split("/documents/")[1].split("/")[1];
  if (!families.has(address)) families.set(address, { phones: 0, counting: 0, days: new Map() });
  const family = families.get(address);
  family.phones++;
  const days = readDays(row.document.fields?.usage?.stringValue);
  if (!days) continue;
  family.counting++;
  for (const [day, sent, map] of days) {
    for (const totals of [family.days, everyone]) {
      const soFar = totals.get(day) ?? { sent: 0, map: 0 };
      totals.set(day, { sent: soFar.sent + sent, map: soFar.map + map });
    }
  }
}

if (families.size === 0) console.log("No members found.");
for (const [address, { phones, counting, days }] of families) {
  print(`family ${address}  (${counting} of ${phones} phone${phones === 1 ? "" : "s"} counting)`, days);
}
if (families.size > 1) print("all families together", everyone);
