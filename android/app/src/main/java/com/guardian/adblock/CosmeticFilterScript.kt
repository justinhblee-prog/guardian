package com.guardian.adblock

/**
 * Builds the isolated CSS and conservative empty-label cleanup injected into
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

              // Some sites render an empty ad slot whose only visible content is
              // the literal "Advertisement" label, without an ad-related class or
              // id. CSS filter lists cannot reliably identify that placeholder.
              // Hide only a compact ancestor whose complete text is an ad label;
              // do not remove larger page sections or sponsored editorial content.
              var generation = window.__guardianAdLabelGeneration;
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
                      candidate.dataset.guardianAdLabelDisplayValue = candidate.style.getPropertyValue('display');
                      candidate.dataset.guardianAdLabelDisplayPriority = candidate.style.getPropertyPriority('display');
                      candidate.dataset.guardianAdLabelHadDisplay =
                        candidate.style.getPropertyValue('display') ? '1' : '0';
                      candidate.dataset.guardianAdLabelHidden = '1';
                      candidate.style.setProperty('display', 'none', 'important');
                      break;
                    }
                  }
                }
              };
              // Run after layout as well as immediately; some ad placeholders have
              // zero geometry during onPageFinished and become measurable next frame.
              scanAdLabels();
              requestAnimationFrame(function() {
                if (window.__guardianAdLabelGeneration !== generation) return;
                requestAnimationFrame(function() {
                  if (window.__guardianAdLabelGeneration === generation) scanAdLabels();
                });
              });
              window.__guardianAdLabelObserver = new MutationObserver(function() {
                if (window.__guardianAdLabelGeneration !== generation || window.__guardianAdLabelScanQueued) return;
                window.__guardianAdLabelScanQueued = true;
                requestAnimationFrame(function() {
                  window.__guardianAdLabelScanQueued = false;
                  if (window.__guardianAdLabelGeneration === generation) scanAdLabels();
                });
              });
              window.__guardianAdLabelObserver.observe(document.documentElement, {
                childList: true, subtree: true, characterData: true
              });
            })();
        """.trimIndent()
    }
}
