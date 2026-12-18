import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
const root=resolve(dirname(fileURLToPath(import.meta.url)),"..");
const require=createRequire(import.meta.url);
const worker=require("../chrome-extension/service-worker.js");
const manifest=JSON.parse(await readFile(resolve(root,"chrome-extension/manifest.json"),"utf8"));
assert.equal(manifest.manifest_version,3);
assert.equal(manifest.background.service_worker,"service-worker.js");
assert.equal(manifest.action.default_popup,"popup.html");
assert.ok(manifest.permissions.includes("declarativeNetRequest"));
assert.ok(manifest.permissions.includes("storage"));
assert.ok(!manifest.permissions.includes("webRequestBlocking"));
for(const file of ["popup.html","popup.css","popup.js"])assert.ok((await readFile(resolve(root,"chrome-extension",file),"utf8")).length>0);
const shared=await readFile(resolve(root,"shared/filter_rules.txt"),"utf8");
const bundled=await readFile(resolve(root,"chrome-extension/rules.txt"),"utf8");
const parsed=worker.parseSharedRules(shared);
assert.deepEqual(worker.parseSharedRules(bundled),parsed);
assert.equal(parsed.length,26);
assert.ok(parsed.some(rule=>rule.domain==="ad00.inews24.com"),"iNews24 ad host must be included in Chrome DNR rules");
// Korean ad networks reported as unblocked by users must reach the Chrome DNR rules too.
for(const domain of [
  "adfit.kakao.com","ad.daum.net","dable.io","mobon.net","realclick.co.kr",
  "widerplanet.com","exelbid.com","adop.cc","adcr.naver.com",
  "searchad-phinf.pstatic.net","acecounter.com",
  "veta.naver.com","tivan.naver.com","ader.naver.com","recoshopping.naver.com"
]){
  assert.ok(parsed.some(rule=>rule.domain===domain&&rule.action==="block"),
    `Korean ad domain must be blocked in Chrome DNR rules: ${domain}`);
}
// Shared content CDNs must never be blocked wholesale.
assert.ok(!parsed.some(rule=>rule.domain==="daumcdn.net"),"Shared Daum CDN must not be blocked");
assert.ok(!parsed.some(rule=>rule.domain==="pstatic.net"),"Shared Naver CDN must not be blocked");
assert.ok(!parsed.some(rule=>rule.domain==="naver.com"||rule.domain==="nid.naver.com"),"The Naver portal and its sign-in must not be blocked");
assert.ok(!parsed.some(rule=>rule.domain==="s.pstatic.net"),"Naver content CDN must not be blocked");
const rules=worker.toDynamicRules(parsed);
assert.equal(rules.length,parsed.length);
assert.equal(rules[0].action.type,"block");
assert.deepEqual(rules[0].condition.requestDomains,["doubleclick.net"]);
assert.equal(rules.find(rule=>rule.condition.requestDomains[0]==="doubleclick.net").priority,1);
assert.throws(()=>worker.parseSharedRules("block=not a domain"),/Unsupported shared rule/);
assert.throws(()=>worker.parseSharedRules("block=-invalid.example"),/Invalid domain/);
console.log("Chrome MV3 manifest, popup, shared-rule parity, DNR conversion and parser rejection tests passed.");
