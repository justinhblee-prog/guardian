package com.guardian.adblock

/**
 * Builds the isolated CSS and conservative empty-slot cleanup injected into
 * Guardian's own WebView. Keep this source shared with instrumentation tests.
 */
object CosmeticFilterScript {
    private fun cleanup(): String = """
        (function() {
          if (window.__guardianAdLabelObserver) {
            window.__guardianAdLabelObserver.disconnect();
            window.__guardianAdLabelObserver = null;
          }
          window.__guardianAdLabelScanQueued = false;
          window.__guardianAdLabelGeneration = (window.__guardianAdLabelGeneration || 0) + 1;
          var old = document.getElementById('guardian-cosmetic-style');
          if (old) old.remove();
          document.querySelectorAll('[data-guardian-ad-label-hidden="1"]').forEach(function(element) {
            if (element.dataset.guardianAdLabelHadDisplay === '1') {
              element.style.setProperty(
                'display',
                element.dataset.guardianAdLabelDisplayValue || '',
                element.dataset.guardianAdLabelDisplayPriority || ''
              );
            } else {
              element.style.removeProperty('display');
            }
            delete element.dataset.guardianAdLabelHidden;
            delete element.dataset.guardianAdLabelHadDisplay;
            delete element.dataset.guardianAdLabelDisplayValue;
            delete element.dataset.guardianAdLabelDisplayPriority;
          });
        })();
    """.trimIndent()

    /** Remove only Guardian-owned cosmetic changes and restore prior inline display styles. */
    fun clear(): String = cleanup()

    fun build(css: String): String {
        val encoded = org.json.JSONObject.quote(css)
        return cleanup() + "\n" + """
            (function() {
              var style = document.createElement('style');
              style.id = 'guardian-cosmetic-style';
              style.textContent = $encoded;
              (document.head || document.documentElement).appendChild(style);

              var generation = window.__guardianAdLabelGeneration;
              var labels = new Set([
                'advertisement', 'advertisement space',
                'sponsored advertisement', 'your ad here',
                'ad placeholder', 'ads by google'
              ]);
              var adMarkerSelector = [
                'iframe[src*="doubleclick.net"]',
                'iframe[src*="googlesyndication.com"]',
                'iframe[src*="adservice.google"]',
                'iframe[id^="google_ads_iframe"]',
                'ins.adsbygoogle', '[data-google-query-id]',
                '[data-ad-slot]', '[data-ad-client]', '[data-ad-unit]',
                '[id^="aswift_"]'
              ].join(',');
              var normalizeAdLabel = function(value) {
                return (value || '').replace(/\\s+/g, ' ').trim().toLowerCase();
              };
              var rememberAndHide = function(element) {
                if (!element || element.dataset.guardianAdLabelHidden === '1') return;
                element.dataset.guardianAdLabelDisplayValue = element.style.getPropertyValue('display');
                element.dataset.guardianAdLabelDisplayPriority = element.style.getPropertyPriority('display');
                element.dataset.guardianAdLabelHadDisplay =
                  element.style.getPropertyValue('display') ? '1' : '0';
                element.dataset.guardianAdLabelHidden = '1';
                element.style.setProperty('display', 'none', 'important');
              };
              var hasOnlyAdContent = function(element) {
                if ((element.textContent || '').trim()) return false;
                var descendants = element.querySelectorAll('*');
                for (var i = 0; i < descendants.length; i++) {
                  var child = descendants[i];
                  if (child.matches(adMarkerSelector)) continue;
                  if (/^(A|BUTTON|IMG|VIDEO|AUDIO|CANVAS|FORM|INPUT|SELECT|TEXTAREA)$/.test(child.tagName)) {
                    return false;
                  }
                  if (!/^(DIV|SPAN|INS|IFRAME)$/.test(child.tagName)) return false;
                  if (child.tagName === 'IFRAME' &&
                      !child.matches('iframe[src*="doubleclick.net"], iframe[src*="googlesyndication.com"], iframe[src*="adservice.google"], iframe[id^="google_ads_iframe"]')) {
                    return false;
                  }
                }
                return descendants.length > 0;
              };
              var scanAdSlots = function() {
                if (!document.body) return;
                // A blocked iframe/ins can disappear visually while its outer
                // layout wrapper retains a fixed height. Collapse only an empty
                // wrapper around a positively identified ad marker.
                document.querySelectorAll(adMarkerSelector).forEach(function(marker) {
                  var candidate = marker;
                  var best = null;
                  for (var depth = 0; depth < 5 && candidate && candidate !== document.body; depth++) {
                    if (candidate.matches('main, article, header, footer, nav, body')) break;
                    if (candidate.matches('div, section, aside') && hasOnlyAdContent(candidate)) {
                      var rect = candidate.getBoundingClientRect();
                      if (rect.width >= 160 && rect.height >= 35 && rect.height <= 600) best = candidate;
                    }
                    candidate = candidate.parentElement;
                  }
                  if (best) rememberAndHide(best);
                });

                // Also handle unmarked slots whose only visible content is an
                // explicit ad label; never hide a larger article/page section.
                var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
                var textNode;
                while ((textNode = walker.nextNode())) {
                  if (!labels.has(normalizeAdLabel(textNode.nodeValue))) continue;
                  candidate = textNode.parentElement;
                  for (var labelDepth = 0; labelDepth < 6 && candidate; labelDepth++, candidate = candidate.parentElement) {
                    if (candidate === document.body || candidate.matches('main, article')) continue;
                    if (candidate.dataset && candidate.dataset.guardianAdLabelHidden === '1') break;
                    if (!labels.has(normalizeAdLabel(candidate.textContent))) continue;
                    var labelRect = candidate.getBoundingClientRect();
                    if (labelRect.width >= 160 && labelRect.height >= 35 && labelRect.height <= 600) {
                      rememberAndHide(candidate);
                      break;
                    }
                  }
                }
              };
              scanAdSlots();
              requestAnimationFrame(function() {
                if (window.__guardianAdLabelGeneration !== generation) return;
                requestAnimationFrame(function() {
                  if (window.__guardianAdLabelGeneration === generation) scanAdSlots();
                });
              });
              window.__guardianAdLabelObserver = new MutationObserver(function() {
                if (window.__guardianAdLabelGeneration !== generation || window.__guardianAdLabelScanQueued) return;
                window.__guardianAdLabelScanQueued = true;
                requestAnimationFrame(function() {
                  window.__guardianAdLabelScanQueued = false;
                  if (window.__guardianAdLabelGeneration === generation) scanAdSlots();
                });
              });
              window.__guardianAdLabelObserver.observe(document.documentElement, {
                childList: true, subtree: true, characterData: true, attributes: true,
                attributeFilter: ['src', 'id', 'class', 'data-ad-slot', 'data-ad-client', 'data-ad-unit']
              });
            })();
        """.trimIndent()
    }
}
