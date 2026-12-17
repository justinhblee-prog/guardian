import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import {
  effectiveLicenseStatus, filterLicenses, sortLicenses, summarizeLicenses, validateIssueInput
} from "../admin/admin-model.mjs";

const now = Date.parse("2026-11-17T00:00:00Z");
const licenses = [
  { id: "a", license_ref: "GDN-A", status: "active", expires_at: "2026-12-01T00:00:00Z", created_at: "2026-11-01T00:00:00Z", active_devices: 1 },
  { id: "b", license_ref: "GDN-B", status: "active", expires_at: "2026-11-16T00:00:00Z", created_at: "2026-11-03T00:00:00Z", active_devices: 0 },
  { id: "c", license_ref: "GDN-C", status: "revoked", expires_at: "2027-01-01T00:00:00Z", created_at: "2026-11-02T00:00:00Z", active_devices: 0 }
];

test("effective status treats expired timestamps as expired without changing API data", () => {
  assert.equal(effectiveLicenseStatus(licenses[0], now), "active");
  assert.equal(effectiveLicenseStatus(licenses[1], now), "expired");
  assert.equal(effectiveLicenseStatus(licenses[2], now), "revoked");
  assert.equal(licenses[1].status, "active");
});

test("summary counts active, expired and revoked licenses", () => {
  assert.deepEqual(summarizeLicenses(licenses, now), { total: 3, active: 1, expired: 1, revoked: 1 });
});

test("search and status filters compose", () => {
  assert.deepEqual(filterLicenses(licenses, "gdn-b", "all", now), [licenses[1]]);
  assert.deepEqual(filterLicenses(licenses, "", "expired", now), [licenses[1]]);
  assert.deepEqual(filterLicenses(licenses, "gdn", "active", now), [licenses[0]]);
});

test("license sorting supports expiry, device count and newest", () => {
  assert.deepEqual(sortLicenses(licenses, "expiry").map(item => item.id), ["b", "a", "c"]);
  assert.deepEqual(sortLicenses(licenses, "devices").map(item => item.id), ["a", "b", "c"]);
  assert.deepEqual(sortLicenses(licenses, "newest").map(item => item.id), ["b", "c", "a"]);
});

test("license issue form accepts only bounded integer values", () => {
  assert.deepEqual(validateIssueInput("365", "2"), { validDays: 365, maxDevices: 2, planCode: "custom" });
  assert.deepEqual(validateIssueInput("30", "2", "monthly_30d"), { validDays: 30, maxDevices: 2, planCode: "monthly_30d" });
  assert.throws(() => validateIssueInput("31", "2", "monthly_30d"), /상품과 유효 기간/);
  assert.deepEqual(validateIssueInput("0", "2", "lifetime"), {
    validDays: 0, maxDevices: 2, planCode: "lifetime"
  });
  assert.throws(() => validateIssueInput("30", "2", "lifetime"), /영구 라이선스/);
  for (const [days, devices] of [["0", "1"], ["36501", "1"], ["1.5", "1"], ["365", "0"], ["365", "21"], ["365", "1.5"]]) {
    assert.throws(() => validateIssueInput(days, devices), RangeError);
  }
});


test("new license issuance defaults to three devices in the UI and API", async () => {
  const html = await readFile(new URL("../admin/index.html", import.meta.url), "utf8");
  const runtime = await readFile(new URL("../src/license-api-runtime.mjs", import.meta.url), "utf8");
  const assets = await readFile(new URL("../src/admin-assets.mjs", import.meta.url), "utf8");
  assert.match(html, /id="devices"[^>]*value="3"/);
  assert.match(runtime, /const maxDevices = Number\.isInteger\(body\.maxDevices\) \? body\.maxDevices : 3;/);
  assert.match(assets, /value=\\\"3\\\"/);
});

test("admin dashboard exposes responsive management controls and visible operation status", async () => {
  const html = await readFile(new URL("../admin/index.html", import.meta.url), "utf8");
  for (const id of ["connect", "sendCode", "adminEmail", "adminOtp", "otpRow", "status", "dashboard", "statTotal", "statActive", "statExpired", "statRevoked", "issue", "search", "statusFilter", "sortOrder", "refresh", "disconnect", "licenses", "applications", "refreshApplications", "events", "customerName", "customerEmail", "orderRef", "customerSearch", "refreshCustomers", "customers"]) {
    assert.match(html, new RegExp(`id=["']${id}["']`));
  }
  assert.ok(html.indexOf('id="status"') < html.indexOf('id="authPanel"'), "operation status must remain visible after authentication");
  assert.match(html, /<meta name="viewport" content="width=device-width,initial-scale=1">/);
  assert.match(html, /@media\(max-width:850px\)/);
  assert.match(html, /@media\(max-width:560px\)/);
  assert.match(html, /<script type="module" src="\/admin\.js"><\/script>/);
});

test("PRO license applications are visible in the authenticated admin approval inbox", async () => {
  const html = await readFile(new URL("../admin/index.html", import.meta.url), "utf8");
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  assert.match(html, /PRO 라이선스 신청/);
  assert.match(html, /id="applications"/);
  assert.match(js, /\/v1\/admin\/licenses\/applications/);
  assert.match(js, /승인 및 PRO 키 발급/);
  assert.match(js, /\/approve/);
  assert.match(js, /\/reject/);
});

test("admin browser code does not persist credentials or inject API data as HTML", async () => {
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  assert.doesNotMatch(js, /\b(?:localStorage|sessionStorage)\b/);
  assert.doesNotMatch(js, /\.innerHTML\s*=/);
  assert.match(js, /credentials: "same-origin"/);
  assert.match(js, /\/v1\/admin\/auth\/config/);
  assert.match(js, /\/v1\/admin\/auth\/neon-session/);
  assert.match(js, /email-otp\/send-verification-otp/);
  assert.match(js, /sign-in\/email-otp/);
  assert.match(js, /get-session/);
  assert.doesNotMatch(js, /neonAuthRequest\(authBaseUrl, '\/token'/);
  assert.match(js, /setBusy\(false\);\s*await load\(\)/);
  assert.doesNotMatch(js, /startGoogleAdminSignIn|completeGoogleAdminSignIn|sign-in\/social/);
  assert.doesNotMatch(js, /statusText\(/);
  assert.equal((js.match(/function setStatus/g) || []).length, 1);
  assert.match(js, /setStatus\(/);
  assert.doesNotMatch(js, /authorization:\s*`Bearer/);
  assert.match(js, /textContent/);
});

test("customer directory is wired to the authenticated API and renders customer data as text", async () => {
  const html = await readFile(new URL("../admin/index.html", import.meta.url), "utf8");
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  assert.match(html, /id="customers"/);
  assert.match(js, /api\("\/v1\/admin\/customers"\)/);
  assert.match(js, /customerItems = customers\.customers \|\| \[\]/);
  assert.match(js, /name\.textContent = item\.name/);
  assert.match(js, /email\.textContent = item\.email/);
  assert.match(js, /JSON\.stringify\(\{ \.\.\.input/);
  assert.doesNotMatch(js, /\.innerHTML\s*=/);
});

test("customer migration is additive and protects email uniqueness", async () => {
  const migration = await readFile(new URL("../migrations/004_customers.sql", import.meta.url), "utf8");
  assert.match(migration, /CREATE TABLE IF NOT EXISTS customers/);
  assert.match(migration, /CREATE UNIQUE INDEX IF NOT EXISTS customers_email_lower_uq ON customers \(lower\(email\)\)/);
  assert.match(migration, /ADD COLUMN IF NOT EXISTS customer_id/);
  assert.doesNotMatch(migration, /DROP TABLE|TRUNCATE|DELETE FROM/i);
});

test("support inbox and license plan controls are wired without replacing the customer directory", async () => {
  const html = await readFile(new URL("../admin/index.html", import.meta.url), "utf8");
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  assert.match(html, /id="planPreset"/);
  assert.match(html, /id="supportTickets"/);
  assert.match(html, /id="customers"/);
  assert.match(js, /api\("\/v1\/admin\/support\/tickets"\)/);
  assert.match(js, /supportItems = support\.tickets \|\| \[\]/);
  assert.match(js, /renderSupportTickets\(\)/);
  assert.match(js, /validateIssueInput\(\$\("days"\)\.value, \$\("devices"\)\.value, \$\("planPreset"\)\.value\)/);
  assert.doesNotMatch(js, /\.innerHTML\s*=/);
});

test("administrator OTP migration creates only additive challenge and hashed-session tables", async () => {
  const migration = await readFile(new URL("../migrations/007_admin_email_otp_sessions.sql", import.meta.url), "utf8");
  assert.match(migration, /CREATE TABLE IF NOT EXISTS guardian_admin_auth_challenges/);
  assert.match(migration, /CREATE TABLE IF NOT EXISTS guardian_admin_sessions/);
  assert.match(migration, /code_hash/);
  assert.match(migration, /token_hash/);
  assert.doesNotMatch(migration, /DROP TABLE|TRUNCATE|DELETE FROM/i);
});

test("administrator email OTP settings are documented without committing credentials", async () => {
  const env = await readFile(new URL("../.env.example", import.meta.url), "utf8");
  for (const key of ["GUARDIAN_ADMIN_EMAIL=", "GUARDIAN_ADMIN_AUTH_SECRET=", "GUARDIAN_ADMIN_SMTP_HOST=", "GUARDIAN_ADMIN_SMTP_USER=", "GUARDIAN_ADMIN_SMTP_PASS=", "GUARDIAN_ADMIN_SMTP_FROM="]) assert.match(env, new RegExp(key));
  assert.doesNotMatch(env, /smtp\\.gmail\\.com.*real-password/i);
});


test("lifetime license migration makes only the license expiry nullable", async () => {
  const migration = await readFile(new URL("../migrations/010_lifetime_licenses.sql", import.meta.url), "utf8");
  assert.match(migration, /ALTER TABLE licenses ALTER COLUMN expires_at DROP NOT NULL/);
  assert.match(migration, /NULL means lifetime/);
  assert.doesNotMatch(migration, /DROP TABLE|TRUNCATE|DELETE FROM/i);
});

test("web admin exposes lifetime issuance, approval and a perpetual expiry label", async () => {
  const html = await readFile(new URL("../admin/index.html", import.meta.url), "utf8");
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  assert.match(html, /option value="lifetime">Pro 영구 · 만료 없음/);
  assert.match(js, /\["lifetime","영구 · 만료 없음"\]/);
  assert.match(js, /if \(value == null\) return "영구"/);
  assert.match(js, /item\.expires_at == null \? "영구"/);
  assert.match(js, /preset === "lifetime"/);
});


test("web admin exposes audited license-key reveal and SMTP delivery retry controls", async () => {
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  const runtime = await readFile(new URL("../src/license-api-runtime.mjs", import.meta.url), "utf8");
  assert.match(runtime, /email_delivery_status,l\.email_last_sent_at/);
  assert.match(runtime, /key_available/);
  assert.ok(runtime.includes("'/v1/admin/licenses/*/key'"));
  assert.match(runtime, /const licenseKeyMatch =/);
  assert.ok(runtime.includes("'/v1/admin/licenses/*/email'"));
  assert.match(runtime, /deliverIssuedLicenseEmail/);
  assert.match(js, /발급 키 보기/);
  assert.match(js, /발급 이메일 재전송/);
  assert.match(js, /\/v1\/admin\/licenses\/\$\{encodeURIComponent\(item\.id\)\}\/key/);
  assert.match(js, /\/v1\/admin\/licenses\/\$\{encodeURIComponent\(item\.id\)\}\/email/);
  assert.match(js, /navigator\.clipboard\.writeText\(result\.licenseKey\)/);
  assert.match(js, /email_delivery_status === "sent"/);
  assert.match(js, /email_sent:/);
  assert.match(js, /email_failed:/);
  assert.doesNotMatch(js, /\.innerHTML\s*=/);
});

test("customer history and audited license extension are wired to the current API runtime", async () => {
  const runtime = await readFile(new URL("../src/license-api-runtime.mjs", import.meta.url), "utf8");
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  assert.match(runtime, /async function listCustomerLicenses/);
  assert.match(runtime, /customerLicensesMatch/);
  assert.match(runtime, /async function extendLicense/);
  assert.match(runtime, /validDays/);
  assert.match(runtime, /extended/);
  assert.match(js, /고객 라이선스 내역/);
  assert.match(js, /\/v1\/admin\/customers\//);
  assert.match(js, /\/extend/);
  assert.match(js, /기간 연장/);
});


test("admin license list returns and displays the product entitlement tier", async () => {
  const runtime = await readFile(new URL("../src/license-api-runtime.mjs", import.meta.url), "utf8");
  const js = await readFile(new URL("../admin/admin.js", import.meta.url), "utf8");
  const model = await readFile(new URL("../admin/admin-model.mjs", import.meta.url), "utf8");
  assert.match(runtime, /p\.code AS product_code,p\.entitlement AS entitlement/);
  assert.match(runtime, /JOIN products p ON p\.id=l\.product_id/);
  assert.match(js, /라이선스 등급:/);
  assert.match(js, /licenseEntitlementLabel\(item\.entitlement\)/);
  assert.match(model, /normalized === "pro"[\s\S]*프리미엄\(PRO\)/);
});
