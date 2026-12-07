#!/usr/bin/env node
// Resolve the existing GitHub Actions signing secrets without printing values.
// Only the secret NAMES selected for each role are written to the build log.
import fs from "node:fs";
import path from "node:path";

const raw = process.env.ACTIONS_SECRETS_JSON || "{}";
let secrets;
try {
  secrets = JSON.parse(raw);
} catch {
  throw new Error("Could not parse the GitHub Actions secrets context.");
}
if (!secrets || typeof secrets !== "object" || Array.isArray(secrets)) {
  throw new Error("GitHub Actions did not provide a secrets object.");
}

const entries = Object.entries(secrets)
  .filter(([name, value]) => name !== "GITHUB_TOKEN" &&
    typeof value === "string" && value.trim().length > 0);

const normalize = (value) => value.toUpperCase().replace(/[^A-Z0-9]/g, "");
const rank = (name, patterns) => {
  const key = normalize(name);
  for (let i = 0; i < patterns.length; i++) {
    if (patterns[i](key)) return i;
  }
  return Number.MAX_SAFE_INTEGER;
};

function decodeKeystore(value) {
  let compact = String(value).trim();
  compact = compact
    .replace(/-----BEGIN [^-]+-----/g, "")
    .replace(/-----END [^-]+-----/g, "")
    .replace(/\s+/g, "");
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(compact) || compact.length < 160) {
    return null;
  }
  try {
    const decoded = Buffer.from(compact, "base64");
    // PKCS#12 is a DER-encoded ASN.1 sequence; require a plausible binary blob.
    if (decoded.length >= 128 && decoded[0] === 0x30) return decoded;
  } catch {
    // Ignore values that are not Base64 data.
  }
  return null;
}

const keystoreNamePatterns = [
  key => key === "DINOCHROMIUMSKEYSTOREBASE64",
  key => key === "DINOCHROMIUMSKEYSTOREB64",
  key => key === "KEYSTOREBASE64" || key === "KEYSTOREB64",
  key => key.includes("KEYSTORE") && (key.includes("BASE64") || key.includes("B64")),
  key => key.includes("KEYSTORE") && (key.includes("DINO") || key.includes("ANDROID") || key.includes("RELEASE") || key.includes("SIGNING")),
  key => key.includes("P12") || key.includes("PKCS12")
];

const namedKeystoreCandidates = entries
  .filter(([name]) => rank(name, keystoreNamePatterns) !== Number.MAX_SAFE_INTEGER)
  .sort((a, b) => rank(a[0], keystoreNamePatterns) - rank(b[0], keystoreNamePatterns));

let keystoreEntry = null;
let keystoreBytes = null;
for (const entry of namedKeystoreCandidates) {
  const decoded = decodeKeystore(entry[1]);
  if (decoded) {
    keystoreEntry = entry;
    keystoreBytes = decoded;
    break;
  }
}
if (!keystoreBytes) {
  // Fallback: search all available secret values for a PKCS#12 Base64 payload.
  for (const entry of entries) {
    const decoded = decodeKeystore(entry[1]);
    if (decoded) {
      keystoreEntry = entry;
      keystoreBytes = decoded;
      break;
    }
  }
}

const scoped = (key) => key.includes("DINOCHROMIUMS") || key.includes("DINO") ||
  key.includes("ANDROID") || key.includes("RELEASE") || key.includes("SIGNING") ||
  key.includes("UPLOAD");

function pickSecret(patterns) {
  const candidates = entries
    .filter(([name]) => rank(name, patterns) !== Number.MAX_SAFE_INTEGER)
    .sort((a, b) => rank(a[0], patterns) - rank(b[0], patterns));
  return candidates[0] || null;
}

const storePassword = pickSecret([
  key => key === "DINOCHROMIUMSKEYSTOREPASSWORD",
  key => key === "KEYSTOREPASSWORD" || key === "STOREPASSWORD",
  key => (key.includes("KEYSTORE") || key.includes("STORE")) && (key.includes("PASSWORD") || key.endsWith("PASS") || key.endsWith("PWD")),
  key => scoped(key) && (key.includes("PASSWORD") || key.endsWith("PASS") || key.endsWith("PWD")) && !key.includes("KEYPASSWORD") && !key.includes("KEYPASS") && !key.includes("KEYPWD")
]);

const keyPassword = pickSecret([
  key => key === "DINOCHROMIUMSKEYPASSWORD",
  key => key === "KEYPASSWORD" || key === "KEYPASS",
  key => scoped(key) && (key.includes("KEYPASSWORD") || key.endsWith("KEYPASS") || key.endsWith("KEYPWD"))
]);

const keyAlias = pickSecret([
  key => key === "DINOCHROMIUMSKEYALIAS",
  key => key === "KEYALIAS" || key === "KEYSTOREALIAS",
  key => scoped(key) && key.includes("ALIAS")
]);

const outputDir = path.join(process.env.RUNNER_TEMP || "/tmp", "dinochromiums-signing");
fs.mkdirSync(outputDir, { recursive: true, mode: 0o700 });
fs.chmodSync(outputDir, 0o700);

function writePrivateFile(fileName, contents) {
  const target = path.join(outputDir, fileName);
  fs.writeFileSync(target, contents, { mode: 0o600 });
  fs.chmodSync(target, 0o600);
  return target;
}

if (!keystoreBytes) {
  const visibleNames = entries
    .map(([name]) => name)
    .filter(name => /DINO|KEY|SIGN|STORE|ANDROID|RELEASE|UPLOAD/i.test(name))
    .sort();
  console.error("No Base64 PKCS#12 keystore was found among the available Actions secrets.");
  console.error("Available signing-related secret NAMES (values intentionally hidden): " +
    (visibleNames.join(", ") || "(none found)"));
  process.exit(1);
}
if (!storePassword) {
  const visibleNames = entries
    .map(([name]) => name)
    .filter(name => /DINO|KEY|SIGN|STORE|ANDROID|RELEASE|UPLOAD/i.test(name))
    .sort();
  console.error("Keystore found, but its password secret could not be identified.");
  console.error("Available signing-related secret NAMES (values intentionally hidden): " +
    (visibleNames.join(", ") || "(none found)"));
  process.exit(1);
}

writePrivateFile("release.p12", keystoreBytes);
writePrivateFile("store-password", storePassword[1]);
writePrivateFile("key-password", keyPassword ? keyPassword[1] : storePassword[1]);
writePrivateFile("key-alias", keyAlias ? keyAlias[1] : "");

console.log("Signing material located automatically:");
console.log("  Keystore: " + keystoreEntry[0]);
console.log("  Store password: " + storePassword[0]);
console.log("  Key password: " + (keyPassword ? keyPassword[0] : "(using store password)"));
console.log("  Key alias: " + (keyAlias ? keyAlias[0] : "(single-key keystore auto-selection)"));
console.log("  Secret values were not printed.");
