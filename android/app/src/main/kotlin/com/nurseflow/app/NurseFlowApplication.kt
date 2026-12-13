package com.nurseflow.app

import com.nurseflow.app.core.demo.DemoBackend
import com.nurseflow.app.core.session.MemoryTokenStore

import android.app.Application
import com.kakao.sdk.common.KakaoSdk

open class NurseFlowApplication : Application() {
    lateinit var container: AppContainer
        protected set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.KAKAO_NATIVE_APP_KEY.isNotBlank()) {
            KakaoSdk.init(this, BuildConfig.KAKAO_NATIVE_APP_KEY)
        }
        container = createContainer()
    }

    /** The in-app demo's container: fictional recorded data answered on the device, memory-only session. */
    val demoContainer: AppContainer by lazy {
        AppContainer(this, DemoBackend.BASE_URL, MemoryTokenStore(), demo = DemoBackend {
            assets.open("demo/demo-data.json").bufferedReader().use { it.readText() }
        })
    }

    protected open fun createContainer(): AppContainer = AppContainer(this)
}
