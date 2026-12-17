import test from "node:test";
import assert from "node:assert/strict";
import { effectiveLicenseStatus, licenseEntitlementLabel, sortLicenses, validateIssueInput } from "../admin/admin-model.mjs";

test("fixed license plans preserve their explicit commercial duration", () => {
  assert.deepEqual(validateIssueInput("30", "2", "monthly_30d"), {
    validDays: 30, maxDevices: 2, planCode: "monthly_30d"
  });
  assert.deepEqual(validateIssueInput("90", "2", "quarterly_90d"), {
    validDays: 90, maxDevices: 2, planCode: "quarterly_90d"
  });
  assert.deepEqual(validateIssueInput("365", "2", "annual_365d"), {
    validDays: 365, maxDevices: 2, planCode: "annual_365d"
  });
  assert.deepEqual(validateIssueInput("7", "1", "short_7d"), {
    validDays: 7, maxDevices: 1, planCode: "short_7d"
  });
});

test("custom license duration remains supported", () => {
  assert.deepEqual(validateIssueInput("45", "3", "custom"), {
    validDays: 45, maxDevices: 3, planCode: "custom"
  });
});

test("fixed plan cannot be issued with a mismatched duration", () => {
  assert.throws(() => validateIssueInput("31", "2", "monthly_30d"), /상품과 유효 기간/);
});

test("lifetime plan is accepted without a calendar expiry", () => {
  assert.deepEqual(validateIssueInput("0", "2", "lifetime"), {
    validDays: 0, maxDevices: 2, planCode: "lifetime"
  });
  assert.throws(() => validateIssueInput("365", "2", "lifetime"), /영구 라이선스/);
});

test("unknown plan codes are rejected", () => {
  assert.throws(() => validateIssueInput("30", "2", "other"), /상품 유형/);
});

test("device and duration bounds remain enforced", () => {
  assert.throws(() => validateIssueInput("0", "2", "custom"), /유효 기간/);
  assert.throws(() => validateIssueInput("30", "21", "custom"), /최대 기기/);
});

test("lifetime licenses remain active and sort after dated licenses by expiry", () => {
  const lifetime = { id: "lifetime", status: "active", expires_at: null, created_at: "2026-01-01T00:00:00Z" };
  const dated = { id: "dated", status: "active", expires_at: "2027-01-01T00:00:00Z", created_at: "2026-01-02T00:00:00Z" };
  assert.equal(effectiveLicenseStatus(lifetime, Date.parse("2035-01-01T00:00:00Z")), "active");
  assert.deepEqual(sortLicenses([lifetime, dated], "expiry").map(item => item.id), ["dated", "lifetime"]);
});


test("license entitlement labels distinguish PRO, FREE and missing values", () => {
  assert.equal(licenseEntitlementLabel("pro"), "프리미엄(PRO)");
  assert.equal(licenseEntitlementLabel("PRO"), "프리미엄(PRO)");
  assert.equal(licenseEntitlementLabel("free"), "무료(FREE)");
  assert.equal(licenseEntitlementLabel(null), "등급 정보 없음");
});
