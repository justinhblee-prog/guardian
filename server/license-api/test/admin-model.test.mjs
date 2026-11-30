import test from "node:test";
import assert from "node:assert/strict";
import { formatAdminDate, validateIssueInput } from "../admin/admin-model.mjs";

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


test("perpetual licenses use zero duration and remain a supported plan", () => {
  assert.deepEqual(validateIssueInput("0", "2", "lifetime"), {
    validDays: 0, maxDevices: 2, planCode: "lifetime"
  });
  assert.throws(() => validateIssueInput("365", "2", "lifetime"), /영구 라이선스/);
});

test("unknown plan codes are rejected", () => {
  assert.throws(() => validateIssueInput("30", "2", "unknown"), /상품 유형/);
});

test("device and duration bounds remain enforced", () => {
  assert.throws(() => validateIssueInput("0", "2", "custom"), /기간제 라이선스/);
  assert.throws(() => validateIssueInput("30", "21", "custom"), /최대 기기/);
});

test("missing admin timestamps are not mislabeled as perpetual licenses", () => {
  assert.equal(formatAdminDate(null), "정보 없음");
  assert.equal(formatAdminDate(undefined), "정보 없음");
  assert.equal(formatAdminDate(""), "정보 없음");
  assert.equal(formatAdminDate("not-a-date"), "정보 없음");
});

test("admin timestamp formatter preserves an explicit perpetual label only when requested", () => {
  assert.equal(formatAdminDate(null, "영구"), "영구");
  assert.notEqual(formatAdminDate("2026-11-30T00:00:00.000Z"), "정보 없음");
});
