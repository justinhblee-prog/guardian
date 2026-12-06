import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { adminAssets } from "../src/admin-assets.mjs";

test("embedded Neon admin assets stay synchronized with their editable sources", async () => {
  const [html, js, model] = await Promise.all([
    readFile(new URL("../admin/index.html", import.meta.url), "utf8"),
    readFile(new URL("../admin/admin.js", import.meta.url), "utf8"),
    readFile(new URL("../admin/admin-model.mjs", import.meta.url), "utf8")
  ]);
  assert.equal(adminAssets.html, html);
  assert.equal(adminAssets.js, js);
  assert.equal(adminAssets.model, model);
});

test("embedded admin assets expose perpetual licensing from issue through display", () => {
  assert.match(adminAssets.html, /value="perpetual"/);
  assert.match(adminAssets.html, /min="0"/);
  assert.match(adminAssets.js, /perpetual/);
  assert.match(adminAssets.js, /영구 \(만료 없음\)/);
  assert.match(adminAssets.model, /perpetual: 0/);
});
