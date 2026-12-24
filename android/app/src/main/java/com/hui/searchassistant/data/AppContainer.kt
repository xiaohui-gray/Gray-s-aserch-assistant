package com.hui.searchassistant.data

import android.app.Application
import com.hui.searchassistant.llm.LlmClient
import com.hui.searchassistant.player.Screenshot
import com.hui.searchassistant.search.SearchScraper
import com.hui.searchassistant.search.VideoApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 手写的服务定位器：仓库都是无状态或单例，Viewmodel 直接从这里拿 */
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val crypto = KeystoreCrypto()
    val settings = SettingsRepository(app, crypto, scope)
    val session = Session(settings, scope)
    val llm = LlmClient()
    val videoApi = VideoApi()
    val screenshot = Screenshot()

    /** 隐藏抓取用的 WebView 只在主线程创建，延迟到第一次搜索 */
    val scraper: SearchScraper by lazy { SearchScraper(app) }
}
