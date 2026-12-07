#!/usr/bin/env node
// Resolve existing GitHub Actions signing secrets without printing secret values.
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

const entries = Object.entries(secrets).filter(([name, value]) =>
  name !== "GITHUB_TOKEN" && typeof value === "string" && value.trim().length > 0
);
const normalize = (value) => value.toUpperCase().replace(/[^A-Z0-9]/g, "");
const rank = (name, patterns) => {
  const key = normalize(name);
  for (let i = 0; i < patterns.length; i++) {
    if (patterns[i](key)) return i;
  }
  return Number.MAX_SAFE_INTEGER;
};

function classifyKeystore(bytes) {
  if (!Buffer.isBuffer(bytes) || bytes.length < 128) return null;
  if (bytes.length >= 4 && bytes.readUInt32BE(0) === 0xfeedfeed) {
    return { bytes, type: "JKS", extension: "jks" };
  }
  if (bytes[0] === 0x30) {
    return { bytes, type: "PKCS12", extension: "p12" };
  }
  return null;
}

function decodeKeystore(value) {
  const compact = String(value).trim()
    .replace(/-----BEGIN [^-]+-----/g, "")
    .replace(/-----END [^-]+-----/g, "")
    .replace(/\s+/g, "");
  const base64 = compact.replace(/-/g, "+").replace(/_/g, "/");

  if (/^[A-Za-z0-9+/]+={0,2}$/.test(base64) && base64.length >= 160) {
    const decoded = Buffer.from(base64, "base64");
    const canonical = decoded.toString("base64").replace(/=+$/, "");
    if (canonical === base64.replace(/=+$/, "")) {
      const classified = classifyKeystore(decoded);
      if (classified) return classified;
    }
  }

  if (/^(?:[A-Fa-f0-9]{2}){128,}$/.test(compact)) {
    const classified = classifyKeystore(Buffer.from(compact, "hex"));
    if (classified) return classified;
  }
  return null;
}

const keystoreNamePatterns = [
  key => key === "DINOCHROMIUMSKEYSTOREBASE64" || key === "DINOCHROMIUMSKEYSTOREB64",
  key => key === "KEYSTOREBASE64" || key === "KEYSTOREB64",
  key => key.includes("KEYSTORE") && (key.includes("BASE64") || key.includes("B64")),
  key => key.includes("KEYSTORE") && (
    key.includes("DINO") || key.includes("ANDROID") || key.includes("RELEASE") ||
    key.includes("SIGNING") || key.includes("UPLOAD")
  ),
  key => key.includes("KEYSTORE") || key.includes("P12") || key.includes("PKCS12") ||
    key.endsWith("JKS") || key.endsWith("PFX")
];

const namedKeystoreCandidates = entries
  .filter(([name]) => rank(name, keystoreNamePatterns) !== Number.MAX_SAFE_INTEGER)
  .sort((a, b) => rank(a[0], keystoreNamePatterns) - rank(b[0], keystoreNamePatterns));

let keystoreEntry = null;
let keystore = null;
for (const entry of [...namedKeystoreCandidates, ...entries]) {
  const candidate = decodeKeystore(entry[1]);
  if (candidate) {
    keystoreEntry = entry;
    keystore = candidate;
    break;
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
  key => (key.includes("KEYSTORE") || key.includes("STORE")) &&
    (key.includes("PASSWORD") || key.endsWith("PASS") || key.endsWith("PWD")),
  key => scoped(key) && (key.includes("PASSWORD") || key.endsWith("PASS") || key.endsWith("PWD")) &&
    !key.includes("KEYPASSWORD") && !key.includes("KEYPASS") && !key.includes("KEYPWD")
]);

const keyPassword = pickSecret([
  key => key === "DINOCHROMIUMSKEYPASSWORD",
  key => key === "KEYPASSWORD" || key === "KEYPASS",
  key => scoped(key) && (
    key.includes("KEYPASSWORD") || key.endsWith("KEYPASS") || key.endsWith("KEYPWD")
  )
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
}

function signingSecretNames() {
  return entries
    .map(([name]) => name)
    .filter(name => /DINO|KEY|SIGN|STORE|ANDROID|RELEASE|UPLOAD|ALIAS|PASS/i.test(name))
    .sort();
}

if (!keystore || !keystoreEntry) {
  console.error("No Base64/hex PKCS#12 or JKS keystore was found in the available Actions secrets.");
  console.error("Available signing-related secret NAMES (values intentionally hidden): " +
    (signingSecretNames().join(", ") || "(none found)"));
  process.exit(1);
}
if (!storePassword) {
  console.error("Keystore found, but its store-password secret could not be identified.");
  console.error("Available signing-related secret NAMES (values intentionally hidden): " +
    (signingSecretNames().join(", ") || "(none found)"));
  process.exit(1);
}

const keystoreFile = "release." + keystore.extension;
writePrivateFile(keystoreFile, keystore.bytes);
writePrivateFile("keystore-file", keystoreFile);
writePrivateFile("keystore-type", keystore.type);
writePrivateFile("store-password", storePassword[1]);
writePrivateFile("key-password", keyPassword ? keyPassword[1] : storePassword[1]);
writePrivateFile("key-alias", keyAlias ? keyAlias[1] : "");

console.log("Persistent signing material located automatically:");
console.log("  Keystore secret: " + keystoreEntry[0]);
console.log("  Keystore format: " + keystore.type);
console.log("  Store-password secret: " + storePassword[0]);
console.log("  Key-password secret: " + (keyPassword ? keyPassword[0] : "(using store password)"));
console.log("  Alias secret: " + (keyAlias ? keyAlias[0] : "(single-key keystore auto-selection)"));
console.log("  Secret values were not printed.");
