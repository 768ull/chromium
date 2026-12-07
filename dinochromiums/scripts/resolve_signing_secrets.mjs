#!/usr/bin/env node
// Load one explicit GitHub Actions secret containing the signing bundle.
// Secret values are never printed and temporary files are private to the runner.
import fs from "node:fs";
import path from "node:path";

const rawBundle = process.env.DINOCHROMIUMS_SIGNING_BUNDLE || "";

function parseBundle(text) {
  const values = new Map();
  const lines = text.replace(/^\uFEFF/, "").split(/\r?\n/);
  for (let index = 0; index < lines.length; index++) {
    const line = lines[index];
    if (!line.trim() || line.trimStart().startsWith("#")) continue;
    const separator = line.indexOf("=");
    if (separator < 1) {
      throw new Error("Invalid bundle line " + (index + 1) + ": expected KEY=VALUE.");
    }
    const key = line.slice(0, separator).trim().toUpperCase();
    const value = line.slice(separator + 1).trim();
    if (!/^[A-Z][A-Z0-9_]*$/.test(key)) {
      throw new Error("Invalid field name on bundle line " + (index + 1) + ".");
    }
    if (values.has(key)) {
      throw new Error("Duplicate field in signing bundle: " + key);
    }
    values.set(key, value);
  }
  return values;
}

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
  const compact = String(value || "")
    .replace(/-----BEGIN [^-]+-----/g, "")
    .replace(/-----END [^-]+-----/g, "")
    .replace(/\s+/g, "");
  const base64 = compact.replace(/-/g, "+").replace(/_/g, "/");
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(base64) || base64.length < 160) return null;

  const decoded = Buffer.from(base64, "base64");
  const canonical = decoded.toString("base64").replace(/=+$/, "");
  if (canonical !== base64.replace(/=+$/, "")) return null;
  return classifyKeystore(decoded);
}

// Accept either one combined bundle or the four individual Secrets documented for this repository.
const fields = rawBundle.trim()
  ? parseBundle(rawBundle)
  : new Map([
      ["KEYSTORE_BASE64", process.env.DINOCHROMIUMS_KEYSTORE_BASE64 || process.env.KEYSTORE_BASE64 || process.env.ANDROID_KEYSTORE_BASE64 || ""],
      ["STORE_PASSWORD", process.env.DINOCHROMIUMS_KEYSTORE_PASSWORD || process.env.KEYSTORE_PASSWORD || process.env.STORE_PASSWORD || ""],
      ["KEY_PASSWORD", process.env.DINOCHROMIUMS_KEY_PASSWORD || process.env.KEY_PASSWORD || ""],
      ["KEY_ALIAS", process.env.DINOCHROMIUMS_KEY_ALIAS || process.env.KEY_ALIAS || ""],
      ["EXPECTED_CERT_SHA256", process.env.DINOCHROMIUMS_EXPECTED_CERT_SHA256 || process.env.EXPECTED_CERT_SHA256 || ""],
      ["KEYSTORE_TYPE", process.env.DINOCHROMIUMS_KEYSTORE_TYPE || process.env.KEYSTORE_TYPE || "AUTO"]
    ]);
const keystore = decodeKeystore(fields.get("KEYSTORE_BASE64"));
const storePassword = fields.get("STORE_PASSWORD") || "";
const keyPassword = fields.get("KEY_PASSWORD") || storePassword;
const keyAlias = fields.get("KEY_ALIAS") || "";
const expectedFingerprint = fields.get("EXPECTED_CERT_SHA256") || "";
const requestedType = (fields.get("KEYSTORE_TYPE") || "AUTO").toUpperCase();

if (!keystore) {
  console.error("KEYSTORE_BASE64 is missing, invalid, or is not a Base64 JKS/PKCS#12 keystore.");
  process.exit(1);
}
if (!storePassword) {
  console.error("STORE_PASSWORD is missing from DINOCHROMIUMS_SIGNING_BUNDLE.");
  process.exit(1);
}
if (!["AUTO", "JKS", "PKCS12"].includes(requestedType)) {
  console.error("KEYSTORE_TYPE must be AUTO, JKS, or PKCS12.");
  process.exit(1);
}
if (requestedType !== "AUTO" && requestedType !== keystore.type) {
  console.error("KEYSTORE_TYPE does not match the detected keystore format.");
  process.exit(1);
}
if (expectedFingerprint && !/^[A-Fa-f0-9]{64}$/.test(expectedFingerprint)) {
  console.error("EXPECTED_CERT_SHA256 must contain exactly 64 hexadecimal characters or be blank.");
  process.exit(1);
}

const outputDir = path.join(process.env.RUNNER_TEMP || "/tmp", "dinochromiums-signing");
fs.mkdirSync(outputDir, { recursive: true, mode: 0o700 });
fs.chmodSync(outputDir, 0o700);

function writePrivateFile(name, data) {
  const target = path.join(outputDir, name);
  fs.writeFileSync(target, data, { mode: 0o600 });
  fs.chmodSync(target, 0o600);
}

const keystoreFile = "release." + keystore.extension;
writePrivateFile(keystoreFile, keystore.bytes);
writePrivateFile("keystore-file", keystoreFile);
writePrivateFile("keystore-type", keystore.type);
writePrivateFile("store-password", storePassword);
writePrivateFile("key-password", keyPassword);
writePrivateFile("key-alias", keyAlias);
writePrivateFile("expected-cert-sha256", expectedFingerprint);

console.log("One explicit signing bundle was loaded successfully.");
console.log("Keystore format: " + keystore.type);
console.log("Alias supplied: " + (keyAlias ? "yes" : "no; keystore must contain only one signing key"));
console.log("Expected certificate fingerprint supplied: " + (expectedFingerprint ? "yes" : "no"));
console.log("Secret contents were not printed.");
