import assert from "node:assert/strict";
import fs from "node:fs";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import path from "node:path";

const require = createRequire(import.meta.url);
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const manifest = JSON.parse(fs.readFileSync(path.join(root, "chrome-extension/manifest.json"), "utf8"));
const css = fs.readFileSync(path.join(root, "chrome-extension/cosmetic.css"), "utf8");
const script = fs.readFileSync(path.join(root, "chrome-extension/cosmetic.js"), "utf8");
const { normalizeGuardianAdLabel, shouldHideGuardianAdLabel } = require("../chrome-extension/cosmetic.js");

const contentScript = manifest.content_scripts?.find(entry =>
  entry.matches?.includes("http://*/*") &&
  entry.matches?.includes("https://*/*")
);
assert.ok(contentScript, "Cosmetic content script must run on HTTP and HTTPS pages");
assert.ok(contentScript.css?.includes("cosmetic.css"), "Cosmetic stylesheet must be registered");
assert.ok(contentScript.js?.includes("cosmetic.js"), "Cosmetic DOM observer must be registered");
assert.equal(contentScript.run_at, "document_idle");

// The old broad substring selectors matched normal UI such as "download-banner"
// (downlo|ad-banner), "head-slot" (he|ad-slot) and "thread-unit" (thre|ad-unit).
assert.doesNotMatch(
  css,
  /\[(?:class|id)\*="ad-/i,
  "class/id substring selectors must require a token boundary before 'ad-'"
);

function parseWhereSelectors(source) {
  const block = /:where\(([\s\S]*?)\)\s*\{/.exec(source);
  assert.ok(block, "cosmetic.css must declare a :where(...) rule");
  return block[1].split(",").map(selector => selector.trim()).filter(Boolean);
}

const selectors = parseWhereSelectors(css);

function classTokens(element) {
  return String(element.className || "").trim().split(/\s+/).filter(Boolean);
}

// Evaluates the simple selector forms used in cosmetic.css against a synthetic
// element. Keeping this in the test lets us assert the actual stylesheet, not a
// re-implementation, does not hide normal UI and still hides real ad slots.
function matchesSelector(selector, element) {
  if (selector.startsWith(".")) {
    return classTokens(element).includes(selector.slice(1));
  }
  const tag = element.tagName ? element.tagName.toLowerCase() : undefined;
  const taggedClass = /^([a-z0-9]+)\.([a-z0-9_-]+)$/i.exec(selector);
  if (taggedClass) {
    return tag === taggedClass[1].toLowerCase() && classTokens(element).includes(taggedClass[2]);
  }
  if (/^[a-z0-9]+(-[a-z0-9]+)*$/i.test(selector)) {
    return tag === selector.toLowerCase();
  }
  let attrPart = selector;
  const taggedAttr = /^([a-z0-9]+)(\[.*\])$/i.exec(selector);
  if (taggedAttr) {
    if (tag !== taggedAttr[1].toLowerCase()) return false;
    attrPart = taggedAttr[2];
  }
  const presence = /^\[([a-z-]+)\]$/i.exec(attrPart);
  if (presence) {
    return element[presence[1]] !== undefined;
  }
  const attr = /^\[([a-z-]+)(\^=|\$=|\*=|=)"([^"]*)"(\s+i)?\]$/i.exec(attrPart);
  if (!attr) {
    throw new Error(`Unsupported selector in cosmetic.css test: ${selector}`);
  }
  const [, name, operator, needle, caseFlag] = attr;
  const actualAttribute = name === "class" ? element.className : element[name];
  if (actualAttribute === undefined) return false;
  const raw = String(actualAttribute);
  const fold = value => caseFlag ? value.toLowerCase() : value;
  const actual = fold(raw);
  const expected = fold(needle);
  if (operator === "=") return actual === expected;
  if (operator === "^=") return actual.startsWith(expected);
  if (operator === "$=") return actual.endsWith(expected);
  return actual.includes(expected);
}

function isHiddenByCosmeticCss(element) {
  return selectors.some(selector => matchesSelector(selector, element));
}

for (const selector of [
  ".adsbygoogle",
  ".ad-banner",
  ".ad-placeholder",
  ".ad-placement",
  ".ad-slot-container",
  ".advertisement-container",
  ".google-auto-placed",
  "ins.adsbygoogle",
  "amp-ad",
  '[class^="ad-banner" i]',
  '[class*="-ad-placement" i]',
  '[id^="ad-placeholder" i]',
  '[id*="-ad-slot" i]',
  '[data-ad-slot]',
  '[data-ad-status="empty"]',
  'iframe[src*="doubleclick.net"]',
  'iframe[src*="googlesyndication.com"]',
  // Korean ad networks (reported as leaving empty boxes behind).
  'ins.kakao_ad_area',
  '.kakao_ad_area',
  '[class^="adfit_" i]',
  '[id^="dablewidget" i]',
  '.dable_area',
  '[id^="taboola" i]',
  '[id^="criteo" i]',
  '[id^="mobonDivBanner" i]',
  '[class^="realclickInner" i]',
  '[id^="widerplanet" i]',
  '[id^="ssp-adpost" i]',
  'iframe[src*="veta.naver.com"]',
  'ins.adsbyadop',
  // Naver first-party display-ad slots (the ad markup is part of the page).
  'iframe[id$="_tgtLREC" i]',
  '[id^="nmap_" i]',
  '[id^="gfp_ad_" i]',
  'div[id$="_AD" i]',
  ".ISSUE-BANNER-AD",
  ".MM_DA_BRANDING_BANNER_INNER",
  'iframe[src*="recoshopping.naver.com" i]',
  'a[href^="https://siape.veta.naver.com/" i]',
  '[data-slog-content*=":nad-" i]',
  '[id^="ad_premium_area" i]',
  '[id^="ad_timeboard" i]',
  '[id^="da_public_" i]',
  '[id^="glad_ad_" i]'
]) {
  assert.ok(css.includes(selector), `Missing cosmetic selector: ${selector}`);
}

const normalUiSamples = [
  { className: "download-banner" },
  { className: "upload-banner" },
  { className: "head-banner" },
  { className: "thread-banner" },
  { className: "bread-banner" },
  { className: "download-slot" },
  { className: "upload-slot" },
  { className: "head-slot" },
  { className: "thread-slot" },
  { className: "download-unit" },
  { className: "upload-unit" },
  { className: "head-unit" },
  { className: "download-placeholder" },
  { className: "head-placeholder" },
  { className: "thread-placeholder" },
  { className: "upload-placeholder" },
  { className: "head-placement" },
  { className: "thread-placement" },
  { className: "upload-placement" },
  { className: "card download-banner" },
  { className: "field upload-slot active" },
  { className: "panel thread-unit" },
  { id: "download-banner" },
  { id: "upload-banner" },
  { id: "head-slot" },
  { id: "thread-slot" },
  { id: "download-unit" },
  { id: "head-unit" },
  { id: "upload-placeholder" },
  { id: "thread-placeholder" },
  { id: "head-placement" },
  { id: "download-placement" },
  { ariaLabel: "advertisement-free plan" },
  { "aria-label": "Ads-free plan" },
  { title: "Advertisement policy" },
  { title: "Non-advertisement" },
  { className: "adapter" },
  { className: "download-container" },
  { "data-ad-status": "filled" },
  { "data-ad-status": "served" }
];
for (const sample of normalUiSamples) {
  const element = {
    className: undefined,
    id: undefined,
    "aria-label": undefined,
    title: undefined,
    ...sample
  };
  if (sample.ariaLabel !== undefined) element["aria-label"] = sample.ariaLabel;
  assert.equal(
    isHiddenByCosmeticCss(element),
    false,
    `Normal UI must not be hidden: ${JSON.stringify(sample)}`
  );
}

const adSamples = [
  { className: "adsbygoogle" },
  { className: "ad-banner" },
  { className: "ad-slot" },
  { className: "ad-unit" },
  { className: "ad-placeholder" },
  { className: "ad-placement" },
  { className: "ad-banner-top" },
  { className: "ad-slot-container" },
  { className: "top-ad-banner" },
  { className: "article-ad-slot" },
  { className: "col-ad-unit-box" },
  { className: "x ad-unit y" },
  { className: "ad-placement-inline" },
  { id: "ad-banner" },
  { id: "ad-banner-top" },
  { id: "top-ad-banner" },
  { id: "ad-slot-container" },
  { id: "ad-unit-1" },
  { id: "ad-placeholder" },
  { id: "ad-placement-top" },
  { id: "x-ad-banner-y" },
  { "aria-label": "Advertisement" },
  { "aria-label": "Sponsored advertisement" },
  { title: "Advertisement space" },
  { className: "adunit" },
  { className: "advertisement-container" },
  { className: "advertising-slot" },
  { className: "ads-container" },
  { className: "google-auto-placed" },
  { tagName: "ins", className: "adsbygoogle" },
  { tagName: "amp-ad" },
  { "aria-label": "Ads" },
  { "data-ad": "true" },
  { "data-ad-slot": "123" },
  { "data-ad-status": "empty" },
  { "data-ad-status": "blocked" },
  { "data-ad-status": "unfilled" },
  { "data-google-query-id": "abc" },
  { id: "google_ads_iframe_1", tagName: "iframe" },
  { id: "google_ads_iframe_1", tagName: "div" },
  { id: "aswift_2_host" },
  // Naver first-party display-ad slots.
  { id: "main_search_specialda_1_tgtLREC", tagName: "iframe" },
  { id: "gfp_ad_m_naver_home_feed_1" },
  { id: "HOME_AD", tagName: "div" },
  { id: "nmap_news_channel_top" },
  { id: "pc-main-ad-div-p_main_beauty-0" },
  { id: "veta_time2" },
  { id: "ad_timeboard" },
  { id: "da_public_left" },
  { id: "glad_ad_sidebox" },
  { className: "ISSUE-BANNER-AD" },
  { className: "MM_DA_BRANDING_BANNER_INNER" },
  { "data-slog-content": "shp_fnd:nad-a001-02", tagName: "li" },
  { href: "https://siape.veta.naver.com/fxclick?eu=EU1", tagName: "a" },
  { src: "https://recoshopping.naver.com/", tagName: "iframe" },
  // Korean ad-network slots.
  { tagName: "ins", className: "kakao_ad_area" },
  { className: "kakao_ad_area" },
  { id: "kakao_ad_area" },
  { className: "adfit_banner" },
  { id: "dablewidget_v1" },
  { className: "dable_area" },
  { id: "taboola-below-article-thumbnails" },
  { id: "criteo_ad_top" },
  { id: "mobonDivBanner_1" },
  { className: "realclickInner_1" },
  { id: "widerplanet_ad_1" },
  { id: "ssp-adpost" },
  { "data-dable-widget": "true" }
];
// Tag-qualified ad frame selectors must not hide the wrong tag.
assert.equal(
  isHiddenByCosmeticCss({ id: "google_ads_iframe_1", tagName: "span" }),
  false,
  "Tag-qualified ad frame selectors must not hide unrelated tags"
);
for (const sample of adSamples) {
  assert.equal(
    isHiddenByCosmeticCss(sample),
    true,
    `Ad-like element must be hidden: ${JSON.stringify(sample)}`
  );
}

assert.equal(normalizeGuardianAdLabel("  Advertisement\n "), "advertisement");
assert.equal(shouldHideGuardianAdLabel("Advertisement", { width: 300, height: 250 }), true);
assert.equal(shouldHideGuardianAdLabel("Sponsored advertisement", { width: 320, height: 100 }), true);
assert.equal(shouldHideGuardianAdLabel("Advertisement", { width: 120, height: 20 }), false);
assert.equal(shouldHideGuardianAdLabel("Advertisement", { width: 1000, height: 900 }), false);
assert.equal(shouldHideGuardianAdLabel("Sponsored article", { width: 320, height: 250 }), false);
// Korean labels sit on the same empty placeholders as the English ones.
assert.equal(normalizeGuardianAdLabel(" 광고 "), "광고");
assert.equal(shouldHideGuardianAdLabel("광고", { width: 320, height: 250 }), true);
assert.equal(shouldHideGuardianAdLabel("광고", { width: 120, height: 20 }), false);
assert.equal(shouldHideGuardianAdLabel("AD", { width: 300, height: 250 }), true);
assert.equal(shouldHideGuardianAdLabel("광고 문의", { width: 320, height: 250 }), false);
assert.equal(shouldHideGuardianAdLabel("Sponsored links", { width: 320, height: 250 }), true);
assert.match(script, /MutationObserver/);
assert.match(script, /guardianCosmeticHidden/);
assert.match(script, /requestAnimationFrame/);

console.log("Guardian Chrome extension cosmetic selector and Advertisement placeholder tests passed.");
