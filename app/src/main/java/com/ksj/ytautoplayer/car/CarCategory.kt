package com.ksj.ytautoplayer.car

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * 차량 화면(Android Auto) 등록 카테고리 — Coolwalk 분할화면용 WEATHER / 기존 전체화면용 NAVIGATION.
 *
 * 카테고리는 매니페스트 intent-filter 에 선언하는 값이라 런타임에 바꿀 수 없다.
 * 그래서 카테고리별 CarAppService 두 개([YouTubeWeatherCarService] · [YouTubeCarService])를
 * 선언해 두고, PackageManager.setComponentEnabledSetting 으로 항상 정확히 하나만 활성화한다.
 * Android Auto는 다음 연결 때 활성화된 서비스만 찾으므로 모드 변경은 차량 재연결 후 적용된다.
 *
 * - WEATHER (기본): 내비게이션 슬롯을 네이버지도·티맵 등에 남겨 두고, Coolwalk 분할화면에서
 *   내비 옆 칸에 함께 표시된다.
 * - NAVIGATION: 기존 v1.3.0 처럼 내비게이션 슬롯을 차지하고 단독 전체화면으로 실행된다.
 */
enum class CarCategory {
    WEATHER,
    NAVIGATION;

    companion object {
        private const val TAG = "CarCategory"
        private const val PREFS_NAME = "car_screen_mode"
        private const val KEY_MODE = "mode"

        /** 저장된 문자열을 모드로 바꾼다. 값이 없거나 알 수 없으면 기본값 WEATHER. */
        fun fromStored(value: String?): CarCategory =
            entries.firstOrNull { it.name == value } ?: WEATHER

        /** SharedPreferences 에 저장된 현재 모드. */
        fun read(context: Context): CarCategory {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return fromStored(prefs.getString(KEY_MODE, null))
        }

        /**
         * 모드를 저장하고 두 CarAppService 중 해당 모드의 서비스만 활성화한다.
         * 여러 번 불러도 안전하다(이미 같은 상태면 다시 쓰지 않는다).
         *
         * @return 저장값이나 컴포넌트 활성 상태가 실제로 바뀌었으면 true
         */
        fun applyMode(context: Context, category: CarCategory): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val changedPref = prefs.getString(KEY_MODE, null) != category.name
            if (changedPref) {
                prefs.edit().putString(KEY_MODE, category.name).apply()
            }
            val changedNav = setEnabled(context, YouTubeCarService::class.java, category == NAVIGATION)
            val changedWeather =
                setEnabled(context, YouTubeWeatherCarService::class.java, category == WEATHER)
            return changedPref || changedNav || changedWeather
        }

        /**
         * 앱 시작 시 저장된 모드와 실제 컴포넌트 활성 상태를 맞춘다.
         * 저장값이 없으면 기본값(WEATHER)으로 저장한다.
         */
        fun sync(context: Context) {
            val category = read(context)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getString(KEY_MODE, null) != category.name) {
                prefs.edit().putString(KEY_MODE, category.name).apply()
            }
            setEnabled(context, YouTubeCarService::class.java, category == NAVIGATION)
            setEnabled(context, YouTubeWeatherCarService::class.java, category == WEATHER)
        }

        /** DONT_KILL_APP 으로 앱 프로세스를 죽이지 않고 컴포넌트 상태만 바꾼다. */
        private fun setEnabled(context: Context, service: Class<*>, enabled: Boolean): Boolean {
            val state = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            val component = ComponentName(context, service)
            return try {
                val pm = context.packageManager
                if (pm.getComponentEnabledSetting(component) == state) {
                    false
                } else {
                    pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                    true
                }
            } catch (t: RuntimeException) {
                val verb = if (enabled) "활성화" else "비활성화"
                Log.w(TAG, "${service.simpleName} 를 $verb 하지 못했습니다", t)
                false
            }
        }
    }
}
