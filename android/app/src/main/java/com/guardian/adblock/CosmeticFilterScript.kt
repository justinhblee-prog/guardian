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
                'ad placeholder', 'ads by google', 'advertisement.',
                // Korean ad labels used by domestic publishers and ad networks.
                '광고', 'ad', 'ads', 'sponsored',
                'sponsored content', 'sponsored links', 'sponsored stories'
              ]);
              var adMarkerSelector = [
                'iframe[src*="doubleclick.net"]',
                'iframe[src*="googlesyndication.com"]',
                'iframe[src*="adservice.google"]',
                'iframe[id^="google_ads_iframe"]',
                'ins.adsbygoogle', '[data-google-query-id]',
                '[data-ad-slot]', '[data-ad-client]', '[data-ad-unit]', '[data-ad-status="empty"]',
                '[id^="aswift_"]',
                // Korean ad networks. Each marker names one ad platform, so a
                // wrapper holding only these nodes is positively an ad slot.
                'ins.kakao_ad_area', '.kakao_ad_area', '[id^="kakao_ad_area"]',
                '[class^="kakao_ad_"]', '[id^="kakao_ad_"]', '[class^="adfit_"]',
                '[id^="dablewidget"]', '[id^="dable_widget"]', '.dable_area',
                '[class^="dable_"]', 'iframe[src*="dable.io"]',
                '[id^="taboola"]', '[class^="taboola"]',
                '[id^="criteo"]', '[class^="criteo"]', 'iframe[src*="criteo."]',
                '[id^="mobon"]', '[class^="mobon"]', 'iframe[src*="mobon.net"]',
                '[id^="realclick"]', '[class^="realclickInner"]', 'iframe[src*="realclick.co.kr"]',
                '[id^="widerplanet"]', '[class^="widerplanet"]',
                '[id^="ssp-adpost"]', '[id^="naver_adpost"]', '[class^="adpost"]',
                'iframe[src*="veta.naver.com"]', 'ins.adsbyadop',
                // Naver first-party display-ad slots. Naver serves these ads from its
                // own hosts, so the slot itself is the marker: DA creative frames
                // (`*_tgtLREC`), the mobile `nmap_` ad platform, home-feed `gfp_ad_`
                // and `MM_homefeed_ad` slots, the `#HOME_AD` banner, the news ad card
                // (`glad_ad_`, `comp_news_ad`) and search `:nad-` ad items.
                'iframe[id$="_tgtLREC"]', '[id^="nmap_"]', '[id^="gfp_ad_"]',
                '[id^="MM_homefeed_ad"]', '[id^="HOME_AD"]',
                '[id^="pc-main-ad-"]', '[id^="right-ad-"]', '[id^="veta_"]',
                '[id^="ad_timeboard"]', '[id^="da_public_"]', '[id^="glad_ad_"]',
                'iframe[src*="recoshopping.naver.com"]',
                'a[href^="https://siape.veta.naver.com/"]',
                '[data-slog-content*=":nad-"]', '[data-slog-content*=":pmax-"]'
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
              // Every branch must lead to a positively identified ad marker.
              // An unrelated empty DIV beside an ad iframe is not sufficient.
              var isAdOnlyBranch = function(node) {
                if (node.nodeType === Node.TEXT_NODE) return !node.nodeValue.trim();
                if (node.nodeType !== Node.ELEMENT_NODE) return true;
                if (node.matches(adMarkerSelector)) return true;
                if (!/^(DIV|SECTION|ASIDE|SPAN|INS)$/.test(node.tagName)) return false;
                if (!node.childNodes.length) return false;
                for (var i = 0; i < node.childNodes.length; i++) {
                  if (!isAdOnlyBranch(node.childNodes[i])) return false;
                }
                return true;
              };
              var hasOnlyAdContent = function(element) {
                if (!element.matches(adMarkerSelector) && !element.querySelector(adMarkerSelector)) return false;
                return isAdOnlyBranch(element);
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
                  var labelCandidate = textNode.parentElement;
                  for (var labelDepth = 0; labelDepth < 6 && labelCandidate; labelDepth++, labelCandidate = labelCandidate.parentElement) {
                    if (labelCandidate === document.body || labelCandidate.matches('main, article')) continue;
                    if (labelCandidate.dataset && labelCandidate.dataset.guardianAdLabelHidden === '1') break;
                    if (!labels.has(normalizeAdLabel(labelCandidate.textContent))) continue;
                    var labelRect = labelCandidate.getBoundingClientRect();
                    if (labelRect.width >= 160 && labelRect.height >= 35 && labelRect.height <= 600) {
                      rememberAndHide(labelCandidate);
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
                attributeFilter: ['src', 'id', 'class', 'data-ad-slot', 'data-ad-client', 'data-ad-unit', 'data-ad-status']
              });
            })();
        """.trimIndent()
    }
}
