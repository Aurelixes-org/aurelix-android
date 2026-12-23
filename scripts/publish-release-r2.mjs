#!/usr/bin/env node
/**
 * Publish Aurelix for Android signed APKs to Cloudflare R2 and update `android/latest.json`.
 *
 * Usage:
 *   node scripts/publish-release-r2.mjs \
 *     --version 0.1.0 \
 *     --build 1 \
 *     --artifacts-dir ./dist/release \
 *     [--notes "Release notes"] \
 *     [--keep 10]
 *
 *   node scripts/publish-release-r2.mjs --self-test
 */

import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const DEFAULT_PUBLIC_BASE = "https://releases.aurelixes.com";
const DEFAULT_PREFIX = "android";
const DEFAULT_KEEP = 10;

function sha256Hex(data) {
  return crypto.createHash("sha256").update(data).digest("hex");
}

function hmac(key, data) {
  return crypto.createHmac("sha256", key).update(data).digest();
}

function encodeRfc3986(str) {
  return encodeURIComponent(str).replace(
    /[!'()*]/g,
    (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`,
  );
}

function encodeS3Path(key) {
  return key
    .split("/")
    .map((seg) => encodeRfc3986(seg))
    .join("/");
}

function decodeXml(str) {
  return str
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'");
}

export function parseSemver(tag) {
  const clean = tag.replace(/^v/i, "");
  const match = clean.match(/^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?$/);
  if (!match) return null;
  return {
    major: Number(match[1]),
    minor: Number(match[2]),
    patch: Number(match[3]),
    pre: match[4] ?? null,
    raw: tag,
  };
}

export function compareSemverDesc(a, b) {
  const pa = parseSemver(a);
  const pb = parseSemver(b);
  if (!pa && !pb) return b.localeCompare(a);
  if (!pa) return 1;
  if (!pb) return -1;
  if (pa.major !== pb.major) return pb.major - pa.major;
  if (pa.minor !== pb.minor) return pb.minor - pa.minor;
  if (pa.patch !== pb.patch) return pb.patch - pa.patch;
  if (pa.pre === pb.pre) return 0;
  if (pa.pre === null) return -1;
  if (pb.pre === null) return 1;
  return pb.pre.localeCompare(pa.pre);
}

export function selectVersionsToPrune(keys, prefix = DEFAULT_PREFIX, keep = DEFAULT_KEEP) {
  const versionPrefix = `${prefix.replace(/\/+$/, "")}/`;
  const byVersion = new Map();
  for (const key of keys) {
    if (!key.startsWith(versionPrefix)) continue;
    const rest = key.slice(versionPrefix.length);
    const slash = rest.indexOf("/");
    if (slash <= 0) continue;
    const folder = rest.slice(0, slash);
    if (!parseSemver(folder)) continue;
    if (!byVersion.has(folder)) byVersion.set(folder, []);
    byVersion.get(folder).push(key);
  }
  const sortedVersions = [...byVersion.keys()].sort(compareSemverDesc);
  const keptVersions = sortedVersions.slice(0, keep);
  const prunedVersions = sortedVersions.slice(keep);
  const keysToDelete = prunedVersions.flatMap((v) => byVersion.get(v) ?? []);
  return { keptVersions, prunedVersions, keysToDelete };
}

export function buildLatestManifest({
  version,
  build,
  publishedAt = new Date().toISOString(),
  notes = "",
  publicBase = DEFAULT_PUBLIC_BASE,
  prefix = DEFAULT_PREFIX,
  artifacts,
}) {
  assert.ok(parseSemver(version), `Invalid SemVer version: ${version}`);
  assert.ok(Number.isInteger(build) && build > 0, `Invalid build number: ${build}`);

  const base = publicBase.replace(/\/+$/, "");
  const cleanPrefix = prefix.replace(/^\/+|\/+$/g, "");
  const mappedArtifacts = {};
  for (const [abi, info] of Object.entries(artifacts)) {
    mappedArtifacts[abi] = {
      url: `${base}/${cleanPrefix}/v${version}/${info.fileName}`,
      sha256: info.sha256,
      size: info.size,
    };
  }

  return {
    version,
    build,
    publishedAt,
    notes,
    artifacts: mappedArtifacts,
  };
}

export function collectApkArtifacts(artifactsDir, version) {
  const expected = {
    "arm64-v8a": `Aurelix-${version}-arm64-v8a.apk`,
    universal: `Aurelix-${version}-universal.apk`,
  };
  const found = {};
  for (const [abi, fileName] of Object.entries(expected)) {
    const filePath = path.join(artifactsDir, fileName);
    if (!fs.existsSync(filePath)) continue;
    const data = fs.readFileSync(filePath);
    found[abi] = {
      abi,
      fileName,
      filePath,
      data,
      size: data.length,
      sha256: sha256Hex(data),
    };
  }
  if (Object.keys(found).length === 0) {
    throw new Error(
      `No expected APK artifacts found in ${artifactsDir} (expected ${Object.values(expected).join(", ")})`,
    );
  }
  return found;
}

class R2Client {
  constructor({ accountId, accessKeyId, secretAccessKey, bucket }) {
    this.endpoint = `https://${accountId}.r2.cloudflarestorage.com`;
    this.host = `${accountId}.r2.cloudflarestorage.com`;
    this.accessKeyId = accessKeyId;
    this.secretAccessKey = secretAccessKey;
    this.bucket = bucket;
  }

  async signedFetch(method, rawPath, queryParams = {}, body = Buffer.alloc(0), extraHeaders = {}) {
    const now = new Date();
    const amzDate = now.toISOString().replace(/[:-]|\.\d{3}/g, "");
    const dateStamp = amzDate.slice(0, 8);
    const payloadHash = sha256Hex(body);

    const canonicalQuery = Object.keys(queryParams)
      .sort()
      .map((k) => `${encodeRfc3986(k)}=${encodeRfc3986(queryParams[k])}`)
      .join("&");

    const headers = {
      host: this.host,
      "x-amz-content-sha256": payloadHash,
      "x-amz-date": amzDate,
      ...Object.fromEntries(
        Object.entries(extraHeaders).map(([k, v]) => [k.toLowerCase(), v]),
      ),
    };

    const sortedHeaderKeys = Object.keys(headers).sort();
    const canonicalHeaders = sortedHeaderKeys
      .map((k) => `${k}:${String(headers[k]).trim()}\n`)
      .join("");
    const signedHeaders = sortedHeaderKeys.join(";");

    const canonicalRequest = [
      method,
      rawPath,
      canonicalQuery,
      canonicalHeaders,
      signedHeaders,
      payloadHash,
    ].join("\n");

    const scope = `${dateStamp}/auto/s3/aws4_request`;
    const stringToSign = [
      "AWS4-HMAC-SHA256",
      amzDate,
      scope,
      sha256Hex(canonicalRequest),
    ].join("\n");

    const kDate = hmac(`AWS4${this.secretAccessKey}`, dateStamp);
    const kRegion = hmac(kDate, "auto");
    const kService = hmac(kRegion, "s3");
    const kSigning = hmac(kService, "aws4_request");
    const signature = crypto.createHmac("sha256", kSigning).update(stringToSign).digest("hex");

    const authHeader =
      `AWS4-HMAC-SHA256 Credential=${this.accessKeyId}/${scope}, ` +
      `SignedHeaders=${signedHeaders}, Signature=${signature}`;

    const url = `${this.endpoint}${rawPath}${canonicalQuery ? `?${canonicalQuery}` : ""}`;
    const res = await fetch(url, {
      method,
      headers: {
        ...headers,
        authorization: authHeader,
      },
      body: method === "GET" || method === "HEAD" || method === "DELETE" ? undefined : body,
    });

    if (!res.ok) {
      const errText = await res.text().catch(() => "");
      throw new Error(`R2 ${method} ${rawPath} failed (${res.status}): ${errText}`);
    }
    return res;
  }

  async putObject(key, body, contentType, cacheControl) {
    const rawPath = `/${encodeRfc3986(this.bucket)}/${encodeS3Path(key)}`;
    await this.signedFetch("PUT", rawPath, {}, body, {
      "content-type": contentType,
      "cache-control": cacheControl,
    });
  }

  async deleteObject(key) {
    const rawPath = `/${encodeRfc3986(this.bucket)}/${encodeS3Path(key)}`;
    await this.signedFetch("DELETE", rawPath);
  }

  async listKeys(prefix) {
    const keys = [];
    let continuationToken = null;
    while (true) {
      const query = { "list-type": "2", prefix };
      if (continuationToken) query["continuation-token"] = continuationToken;
      const res = await this.signedFetch("GET", `/${encodeRfc3986(this.bucket)}`, query);
      const xml = await res.text();
      for (const match of xml.matchAll(/<Key>([^<]+)<\/Key>/g)) {
        keys.push(decodeXml(match[1]));
      }
      const nextMatch = xml.match(/<NextContinuationToken>([^<]+)<\/NextContinuationToken>/);
      if (!nextMatch) break;
      continuationToken = decodeXml(nextMatch[1]);
    }
    return keys;
  }
}

function parseArgs(argv) {
  const args = {
    selfTest: false,
    version: null,
    build: null,
    artifactsDir: null,
    notes: "",
    publicBase: process.env.R2_PUBLIC_BASE || DEFAULT_PUBLIC_BASE,
    prefix: DEFAULT_PREFIX,
    keep: DEFAULT_KEEP,
  };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === "--self-test") args.selfTest = true;
    else if (arg === "--version") args.version = argv[++i];
    else if (arg === "--build") args.build = Number(argv[++i]);
    else if (arg === "--artifacts-dir") args.artifactsDir = argv[++i];
    else if (arg === "--notes") args.notes = argv[++i] ?? "";
    else if (arg === "--public-base") args.publicBase = argv[++i];
    else if (arg === "--prefix") args.prefix = argv[++i];
    else if (arg === "--keep") args.keep = Number(argv[++i]);
    else throw new Error(`Unknown argument: ${arg}`);
  }
  return args;
}

function runSelfTest() {
  // 1. SemVer descending sort & prune (keep latest 10)
  const sampleKeys = [];
  for (let minor = 1; minor <= 12; minor += 1) {
    sampleKeys.push(`android/v0.${minor}.0/Aurelix-0.${minor}.0-arm64-v8a.apk`);
    sampleKeys.push(`android/v0.${minor}.0/Aurelix-0.${minor}.0-universal.apk`);
  }
  sampleKeys.push("android/latest.json");

  const { keptVersions, prunedVersions, keysToDelete } = selectVersionsToPrune(sampleKeys, "android", 10);
  assert.equal(keptVersions.length, 10);
  assert.equal(keptVersions[0], "v0.12.0");
  assert.equal(keptVersions[9], "v0.3.0");
  assert.deepEqual(prunedVersions, ["v0.2.0", "v0.1.0"]);
  assert.equal(keysToDelete.length, 4);

  // 2. Artifact collection & latest.json manifest generation
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "aurelix-android-r2-test-"));
  try {
    const armBytes = Buffer.from("fake-arm64-apk-payload");
    const uniBytes = Buffer.from("fake-universal-apk-payload");
    fs.writeFileSync(path.join(tmpDir, "Aurelix-0.2.0-arm64-v8a.apk"), armBytes);
    fs.writeFileSync(path.join(tmpDir, "Aurelix-0.2.0-universal.apk"), uniBytes);

    const artifacts = collectApkArtifacts(tmpDir, "0.2.0");
    assert.equal(artifacts["arm64-v8a"].size, armBytes.length);
    assert.equal(artifacts["arm64-v8a"].sha256, sha256Hex(armBytes));
    assert.equal(artifacts.universal.sha256, sha256Hex(uniBytes));

    const manifest = buildLatestManifest({
      version: "0.2.0",
      build: 2,
      publishedAt: "2026-12-23T00:00:00Z",
      notes: "Test release",
      artifacts,
    });
    assert.equal(manifest.version, "0.2.0");
    assert.equal(manifest.build, 2);
    assert.equal(
      manifest.artifacts["arm64-v8a"].url,
      "https://releases.aurelixes.com/android/v0.2.0/Aurelix-0.2.0-arm64-v8a.apk",
    );
    assert.equal(
      manifest.artifacts.universal.url,
      "https://releases.aurelixes.com/android/v0.2.0/Aurelix-0.2.0-universal.apk",
    );
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }

  console.log("[publish-release-r2] Self-test passed.");
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.selfTest) {
    runSelfTest();
    return;
  }

  const requiredEnv = ["R2_ACCOUNT_ID", "R2_ACCESS_KEY_ID", "R2_SECRET_ACCESS_KEY", "R2_BUCKET"];
  const missingEnv = requiredEnv.filter((k) => !process.env[k]);
  if (missingEnv.length > 0) {
    throw new Error(`Missing required environment variables: ${missingEnv.join(", ")}`);
  }
  if (!args.version || !args.build || !args.artifactsDir) {
    throw new Error("Required flags: --version <X.Y.Z> --build <int> --artifacts-dir <dir>");
  }

  const artifacts = collectApkArtifacts(args.artifactsDir, args.version);
  const r2 = new R2Client({
    accountId: process.env.R2_ACCOUNT_ID,
    accessKeyId: process.env.R2_ACCESS_KEY_ID,
    secretAccessKey: process.env.R2_SECRET_ACCESS_KEY,
    bucket: process.env.R2_BUCKET,
  });

  const cleanPrefix = args.prefix.replace(/^\/+|\/+$/g, "");
  for (const info of Object.values(artifacts)) {
    const key = `${cleanPrefix}/v${args.version}/${info.fileName}`;
    console.log(`[publish-release-r2] Uploading ${key} (${info.size} bytes, sha256=${info.sha256})`);
    await r2.putObject(
      key,
      info.data,
      "application/vnd.android.package-archive",
      "public, max-age=31536000, immutable",
    );
  }

  const manifest = buildLatestManifest({
    version: args.version,
    build: args.build,
    notes: args.notes,
    publicBase: args.publicBase,
    prefix: cleanPrefix,
    artifacts,
  });
  const latestKey = `${cleanPrefix}/latest.json`;
  console.log(`[publish-release-r2] Updating ${latestKey} -> v${args.version} (build ${args.build})`);
  await r2.putObject(
    latestKey,
    Buffer.from(`${JSON.stringify(manifest, null, 2)}\n`, "utf8"),
    "application/json; charset=utf-8",
    "public, max-age=60, must-revalidate",
  );

  const allKeys = await r2.listKeys(`${cleanPrefix}/`);
  const { prunedVersions, keysToDelete } = selectVersionsToPrune(allKeys, cleanPrefix, args.keep);
  for (const key of keysToDelete) {
    console.log(`[publish-release-r2] Pruning old artifact: ${key}`);
    await r2.deleteObject(key);
  }
  if (prunedVersions.length > 0) {
    console.log(`[publish-release-r2] Pruned ${prunedVersions.length} old version(s): ${prunedVersions.join(", ")}`);
  }
  console.log("[publish-release-r2] Done.");
}

if (import.meta.url === `file://${process.argv[1]}`) {
  main().catch((err) => {
    console.error(err);
    process.exit(1);
  });
}
