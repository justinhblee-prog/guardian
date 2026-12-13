package com.guardian.adblock

/**
 * Builds the isolated CSS and conservative empty-label cleanup injected into
 * Guardian's own WebView. Keep this source shared with instrumentation tests.
 */
object CosmeticFilterScript {
    fun build(css: String): String {
        val encoded = org.json.JSONObject.quote(css)
        return """
            (function() {
              var old = document.getElementById('guardian-cosmetic-style');
              if (old) old.remove();
              var style = document.createElement('style');
              style.id = 'guardian-cosmetic-style';
              style.textContent = $encoded;
              (document.head || document.documentElement).appendChild(style);

              // Some sites render an empty ad slot whose only visible content is
              // the literal "Advertisement" label, without an ad-related class or
              // id. CSS filter lists cannot reliably identify that placeholder.
              // Hide only a compact ancestor whose complete text is an ad label;
              // do not remove larger page sections or sponsored editorial content.
              var labels = new Set([
                'advertisement', 'advertisement space',
                'sponsored advertisement', 'your ad here',
                'ad placeholder', 'ads by google'
              ]);
              var normalizeAdLabel = function(value) {
                return (value || '').replace(/\\s+/g, ' ').trim().toLowerCase();
              };
              var scanAdLabels = function() {
                if (!document.body) return;
                var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
                var textNode;
                while ((textNode = walker.nextNode())) {
                  if (!labels.has(normalizeAdLabel(textNode.nodeValue))) continue;
                  var candidate = textNode.parentElement;
                  for (var depth = 0; depth < 6 && candidate; depth++, candidate = candidate.parentElement) {
                    if (candidate === document.body || candidate.matches('main, article')) continue;
                    if (candidate.dataset && candidate.dataset.guardianAdLabelHidden === '1') break;
                    if (!labels.has(normalizeAdLabel(candidate.textContent))) continue;
                    var rect = candidate.getBoundingClientRect();
                    if (rect.width >= 160 && rect.height >= 35 && rect.height <= 600) {
                      candidate.dataset.guardianAdLabelHidden = '1';
                      candidate.style.setProperty('display', 'none', 'important');
                      break;
                    }
                  }
                }
              };
              if (window.__guardianAdLabelObserver) window.__guardianAdLabelObserver.disconnect();
              // Run after layout as well as immediately; some ad placeholders have
              // zero geometry during onPageFinished and become measurable next frame.
              scanAdLabels();
              requestAnimationFrame(function() { requestAnimationFrame(scanAdLabels); });
              window.__guardianAdLabelObserver = new MutationObserver(function() {
                if (window.__guardianAdLabelScanQueued) return;
                window.__guardianAdLabelScanQueued = true;
                requestAnimationFrame(function() {
                  window.__guardianAdLabelScanQueued = false;
                  scanAdLabels();
                });
              });
              window.__guardianAdLabelObserver.observe(document.documentElement, {
                childList: true, subtree: true, characterData: true
              });
            })();
        """.trimIndent()
    }
}
