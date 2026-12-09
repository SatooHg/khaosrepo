package com.khaos.goyabu

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class GoyabuPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(GoyabuProvider())
    }
}
