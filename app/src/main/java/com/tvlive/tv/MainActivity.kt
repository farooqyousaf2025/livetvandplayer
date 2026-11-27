package com.tvlive.tv

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Alternative (non-launcher) browser Activity. Hosts the Leanback [MainBrowseFragment].
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(ContextCompat.getColor(this, R.color.bg_primary)))
        setContentView(R.layout.activity_main)
        fragmentManager.beginTransaction()
            .replace(R.id.main_container, MainBrowseFragment())
            .commitAllowingStateLoss()
    }
}
