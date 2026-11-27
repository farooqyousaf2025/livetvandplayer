package com.tvlive.tv

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Settings launcher Activity. Hosts the Leanback [SettingsBrowseFragment].
 */
class SettingsActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(ContextCompat.getColor(this, R.color.bg_primary)))
        setContentView(R.layout.activity_settings)
        fragmentManager.beginTransaction()
            .replace(R.id.settings_container, SettingsBrowseFragment())
            .commitAllowingStateLoss()
    }
}
