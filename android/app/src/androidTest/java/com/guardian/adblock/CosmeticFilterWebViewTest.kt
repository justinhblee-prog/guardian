package com.guardian.adblock

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CosmeticFilterWebViewTest {
    @Test
    fun explicitEmptyAdSlotsCollapseAndLegitimateContentRemainsVisible() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val webViewReady = CountDownLatch(1)
        lateinit var webView: WebView

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    webViewReady.countDown()
                }
            }
            val html = """
                <!doctype html>
                <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                <body>
                  <div id="class-slot" class="ad-slot-container" style="height:160px">Advertisement</div>
                  <div id="data-slot" data-ad-status="empty" style="height:160px"> </div>
                  <div id="label-only-slot" class="plain-layout" style="width:320px;height:120px">ADVERTISEMENT</div>
                  <section id="ad-outer-wrapper" style="width:320px;height:280px;padding:8px">
                    <div id="ad-inner-wrapper" style="width:300px;height:250px">
                      <iframe id="google_ads_iframe_fixture" src="https://securepubads.g.doubleclick.net/gampad/ads"></iframe>
                    </div>
                  </section>
                  <main id="legitimate-content" class="article-content">
                    <h1>Legitimate article headline</h1>
                    <p>Normal page content must remain visible.</p>
                  </main>
                  <div id="ordinary-layout" class="content-container" style="height:160px">
                    Reserved content layout, not an ad.
                  </div>
                </body></html>
            """.trimIndent()
            webView.loadDataWithBaseURL("https://shop.example/", html, "text/html", "UTF-8", null)
        }

        try {
            assertTrue("WebView fixture did not finish loading", webViewReady.await(20, TimeUnit.SECONDS))
            val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
            val css = CosmeticFilterEngine.cssForHost(rules, "shop.example")
            val evaluated = CountDownLatch(1)
            var rawResult: String? = null

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(CosmeticFilterScript.build(css)) {
                    webView.evaluateJavascript(
                        """
                        [
                          getComputedStyle(document.getElementById('class-slot')).display,
                          getComputedStyle(document.getElementById('data-slot')).display,
                          getComputedStyle(document.getElementById('label-only-slot')).display,
                          getComputedStyle(document.getElementById('ad-inner-wrapper')).display,
                          getComputedStyle(document.getElementById('ad-outer-wrapper')).display,
                          getComputedStyle(document.getElementById('legitimate-content')).display,
                          getComputedStyle(document.getElementById('ordinary-layout')).display,
                          document.getElementById('legitimate-content').textContent.includes('Normal page content')
                        ].join('|')
                        """.trimIndent()
                    ) { value ->
                        rawResult = value
                        evaluated.countDown()
                    }
                }
            }

            assertTrue("WebView CSS evaluation timed out", evaluated.await(10, TimeUnit.SECONDS))
            val decoded = JSONTokener(rawResult ?: error("WebView returned no result")).nextValue() as String
            val values = decoded.split('|')
            assertEquals("Expected class-marked empty ad slot to collapse", "none", values[0])
            assertEquals("Expected data-marked empty ad slot to collapse", "none", values[1])
            assertEquals("Expected unclassified Advertisement label placeholder to collapse", "none", values[2])
            assertEquals("The inner ad frame wrapper should be hidden", "none", values[3])
            assertEquals("The empty outer ad wrapper must collapse too", "none", values[4])
            assertEquals("Legitimate article content must remain visible", "block", values[5])
            assertEquals("Unmarked layout must remain visible", "block", values[6])
            assertEquals("Legitimate article text must remain intact", "true", values[7])
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    @Test
    fun koreanAdNetworkSlotsAndKoreanLabelsCollapseInTheWebView() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val webViewReady = CountDownLatch(1)
        lateinit var webView: WebView

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    webViewReady.countDown()
                }
            }
            val html = """
                <!doctype html>
                <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                <body>
                  <div id="kakao-slot" class="kakao_ad_area" style="width:320px;height:120px"></div>
                  <div id="adfit-outer" style="width:320px;height:280px;padding:8px">
                    <div id="adfit-inner" class="adfit_banner" style="width:300px;height:250px"></div>
                  </div>
                  <div id="dable-slot" style="width:320px;height:260px">
                    <div id="dablewidget_v1" style="width:300px;height:250px"></div>
                  </div>
                  <div id="korean-label-slot" style="width:320px;height:120px">광고</div>
                  <section id="article-body" class="article-content" style="width:360px;height:400px">
                    본문 기사 내용입니다. 광고가 아닌 일반 기사 본문은 그대로 보여야 합니다.
                  </section>
                </body></html>
            """.trimIndent()
            webView.loadDataWithBaseURL("https://news.example/", html, "text/html", "UTF-8", null)
        }

        try {
            assertTrue("WebView fixture did not finish loading", webViewReady.await(20, TimeUnit.SECONDS))
            val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
            val css = CosmeticFilterEngine.cssForHost(rules, "news.example")
            val evaluated = CountDownLatch(1)
            var rawResult: String? = null

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(CosmeticFilterScript.build(css)) {
                    webView.evaluateJavascript(
                        """
                        [
                          getComputedStyle(document.getElementById('kakao-slot')).display,
                          getComputedStyle(document.getElementById('adfit-outer')).display,
                          getComputedStyle(document.getElementById('dable-slot')).display,
                          getComputedStyle(document.getElementById('korean-label-slot')).display,
                          getComputedStyle(document.getElementById('article-body')).display,
                          document.getElementById('article-body').textContent.includes('일반 기사 본문')
                        ].join('|')
                        """.trimIndent()
                    ) { value ->
                        rawResult = value
                        evaluated.countDown()
                    }
                }
            }

            assertTrue("Korean ad-slot evaluation timed out", evaluated.await(10, TimeUnit.SECONDS))
            val decoded = JSONTokener(rawResult ?: error("WebView returned no result")).nextValue() as String
            val values = decoded.split('|')
            assertEquals("Kakao AdFit slot must collapse", "none", values[0])
            assertEquals("The empty AdFit wrapper must collapse too", "none", values[1])
            assertEquals("The empty Dable wrapper must collapse too", "none", values[2])
            assertEquals("A Korean 광고 label placeholder must collapse", "none", values[3])
            assertEquals("Korean article content must remain visible", "block", values[4])
            assertEquals("Korean article text must remain intact", "true", values[5])
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    @Test
    fun naverFirstPartyAdSlotsCollapseWithoutHidingNaverContent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val webViewReady = CountDownLatch(1)
        lateinit var webView: WebView

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    webViewReady.countDown()
                }
            }
            // Naver serves its display ads from naver.com itself, so the fixture keeps
            // the real slot ids next to the page areas that must stay visible.
            val html = """
                <!doctype html>
                <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                <body>
                  <div id="HOME_AD" style="width:392px;height:192px">
                    <div id="main_search_specialda_1" style="width:392px;height:192px">
                      <div><iframe id="main_search_specialda_1_tgtLREC" style="width:392px;height:164px"></iframe></div>
                    </div>
                  </div>
                  <div id="gfp_ad_m_naver_home_feed_1" style="width:412px;height:534px">
                    <div><iframe id="gfp_ad_m_naver_home_feed_1_tgtLREC" style="width:412px;height:534px"></iframe></div>
                  </div>
                  <div id="nmap_home_r4" style="width:191px;height:241px">
                    <div><iframe id="nmap_home_r4_tgtLREC"></iframe></div>
                  </div>
                  <div id="shortcut-ad" style="width:64px;height:64px">
                    <a id="shortcut-ad-link" href="https://siape.veta.naver.com/fxclick?eu=EU1"
                       style="display:block;width:64px;height:64px">경희사이버대학</a>
                  </div>
                  <ul id="news-list">
                    <li id="search-ad-item" data-slog-content="shp_fnd:nad-a001-02-000000314783627"
                        style="width:412px;height:238px">광고 상품</li>
                    <li id="search-result-item" data-slog-content="shp_lis:a001-02-000000314783627"
                        style="width:412px;height:120px">일반 상품</li>
                  </ul>
                  <div id="correction-banner" class="grid1 MM_DO_NOT_AD_POSITION"
                       style="width:412px;height:107px">정정 보도 안내</div>
                  <ul id="feed-list" class="cc_clip_list">
                    <li id="feed-item" class="cc_clip_item" style="width:191px;height:241px">기사 제목</li>
                  </ul>
                </body></html>
            """.trimIndent()
            webView.loadDataWithBaseURL("https://m.naver.com/", html, "text/html", "UTF-8", null)
        }

        try {
            assertTrue("WebView fixture did not finish loading", webViewReady.await(20, TimeUnit.SECONDS))
            val rules = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
            val css = CosmeticFilterEngine.cssForHost(rules, "m.naver.com")
            val evaluated = CountDownLatch(1)
            var rawResult: String? = null

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(CosmeticFilterScript.build(css)) {
                    webView.evaluateJavascript(
                        """
                        (function() {
                          var hidden = function(id) {
                            return String(getComputedStyle(document.getElementById(id)).display === 'none');
                          };
                          return [
                            hidden('HOME_AD'),
                            hidden('gfp_ad_m_naver_home_feed_1'),
                            hidden('nmap_home_r4'),
                            hidden('shortcut-ad-link'),
                            hidden('search-ad-item'),
                            hidden('search-result-item'),
                            hidden('correction-banner'),
                            hidden('feed-item'),
                            String(document.getElementById('feed-item').textContent.includes('기사 제목'))
                          ].join('|');
                        })()
                        """.trimIndent()
                    ) { value ->
                        rawResult = value
                        evaluated.countDown()
                    }
                }
            }

            assertTrue("Naver ad-slot evaluation timed out", evaluated.await(10, TimeUnit.SECONDS))
            val decoded = JSONTokener(rawResult ?: error("WebView returned no result")).nextValue() as String
            val values = decoded.split('|')
            assertEquals("m.naver.com #HOME_AD banner must collapse", "true", values[0])
            assertEquals("The gfp_ad_ home-feed slot must collapse", "true", values[1])
            assertEquals("The nmap_ mobile ad slot must collapse", "true", values[2])
            assertEquals("The Veta shortcut ad link must collapse", "true", values[3])
            assertEquals("A Naver search ad item (:nad-) must collapse", "true", values[4])
            assertEquals("An ordinary search result must stay visible", "false", values[5])
            assertEquals("The MM_DO_NOT_AD_POSITION banner must stay visible", "false", values[6])
            assertEquals("The home-feed content card must stay visible", "false", values[7])
            assertEquals("Home-feed content text must stay intact", "true", values[8])
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    @Test
    fun disablingCosmeticFilteringRestoresSlotsAndStopsDynamicHiding() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val webViewReady = CountDownLatch(1)
        lateinit var webView: WebView

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    webViewReady.countDown()
                }
            }
            val html = """
                <!doctype html>
                <html><body>
                  <div id="label-only-slot" style="width:320px;height:120px;display:flex">Advertisement</div>
                </body></html>
            """.trimIndent()
            webView.loadDataWithBaseURL("https://shop.example/", html, "text/html", "UTF-8", null)
        }

        try {
            assertTrue("WebView fixture did not finish loading", webViewReady.await(20, TimeUnit.SECONDS))
            val hidden = CountDownLatch(1)
            var hiddenResult: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(CosmeticFilterScript.build("")) {
                    webView.evaluateJavascript(
                        "getComputedStyle(document.getElementById('label-only-slot')).display"
                    ) { value ->
                        hiddenResult = value
                        hidden.countDown()
                    }
                }
            }
            assertTrue("Ad-label cleanup did not finish", hidden.await(10, TimeUnit.SECONDS))
            assertEquals("Expected the label-only placeholder to be hidden", "none",
                JSONTokener(hiddenResult ?: error("No hidden-state result")).nextValue())

            val restored = CountDownLatch(1)
            var restoredResult: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(CosmeticFilterScript.clear()) {
                    webView.evaluateJavascript(
                        """
                        (function() {
                          var dynamic = document.createElement('div');
                          dynamic.id = 'dynamic-label';
                          dynamic.style.cssText = 'width:320px;height:120px';
                          dynamic.textContent = 'Advertisement';
                          document.body.appendChild(dynamic);
                          return [
                            getComputedStyle(document.getElementById('label-only-slot')).display,
                            getComputedStyle(dynamic).display,
                            String(window.__guardianAdLabelObserver === null)
                          ].join('|');
                        })()
                        """.trimIndent()
                    ) { value ->
                        restoredResult = value
                        restored.countDown()
                    }
                }
            }
            assertTrue("Cosmetic cleanup did not finish", restored.await(10, TimeUnit.SECONDS))
            val decoded = JSONTokener(restoredResult ?: error("No restored-state result")).nextValue() as String
            assertEquals("Toggle off must restore prior styles and stop hiding future placeholders",
                listOf("flex", "block", "true"), decoded.split('|'))
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    @Test
    fun downloadedDomainExceptionPreservesTheSiteSpecificWrapper() {
        val defaults = CosmeticFilterEngine.parse(CosmeticFilterEngine.DEFAULT_RULES)
        val exception = CosmeticFilterEngine.parse(
            listOf("news.example#@#.advertisement-container")
        )
        val merged = CosmeticFilterEngine.merge(listOf(defaults, exception))

        assertTrue(
            "Site exception should preserve the wrapper on its matching host",
            CosmeticFilterEngine.selectorsForHost(merged, "news.example")
                .none { it == ".advertisement-container" }
        )
        assertTrue(
            "The same wrapper should remain blocked on other hosts",
            CosmeticFilterEngine.selectorsForHost(merged, "shop.example")
                .contains(".advertisement-container")
        )
    }

    @Test
    fun disablingCosmeticFilteringCancelsAlreadyQueuedAnimationFrameScans() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val webViewReady = CountDownLatch(1)
        lateinit var webView: WebView

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    webViewReady.countDown()
                }
            }
            webView.loadDataWithBaseURL(
                "https://shop.example/",
                "<!doctype html><html><body><div id='queued-label' style='width:320px;height:120px;display:flex'>Advertisement</div></body></html>",
                "text/html",
                "UTF-8",
                null
            )
        }

        try {
            assertTrue("WebView fixture did not finish loading", webViewReady.await(20, TimeUnit.SECONDS))
            val installedAndCleared = CountDownLatch(1)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(
                    CosmeticFilterScript.build("") + "\n" + CosmeticFilterScript.clear(),
                    null
                )
                installedAndCleared.countDown()
            }
            assertTrue("Could not install and immediately clear cosmetic script",
                installedAndCleared.await(5, TimeUnit.SECONDS))

            // Let the two animation-frame callbacks queued by build() execute.
            // They must observe the incremented generation and leave the page restored.
            Thread.sleep(150)
            val checked = CountDownLatch(1)
            var result: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.evaluateJavascript(
                    """
                    [
                      getComputedStyle(document.getElementById('queued-label')).display,
                      String(document.getElementById('queued-label').dataset.guardianAdLabelHidden === undefined),
                      String(window.__guardianAdLabelObserver === null)
                    ].join('|')
                    """.trimIndent()
                ) { value ->
                    result = value
                    checked.countDown()
                }
            }
            assertTrue("Queued animation-frame scan check timed out", checked.await(10, TimeUnit.SECONDS))
            val decoded = JSONTokener(result ?: error("No queued-scan result")).nextValue() as String
            assertEquals(
                "An already queued animation-frame scan must not re-hide a slot after filtering is disabled",
                listOf("flex", "true", "true"),
                decoded.split('|')
            )
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }
}
