package io.github.ppigazzini.r47zen.shell

import android.view.MenuItem
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import io.github.ppigazzini.r47zen.R

internal fun MaterialToolbar.configureScreenToolbar(
    titleText: CharSequence,
    actionLabel: CharSequence? = null,
    onNavigateUp: () -> Unit,
    onAction: (() -> Unit)? = null,
) {
    title = titleText
    setTitleTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))

    navigationIcon = AppCompatResources.getDrawable(
        context,
        R.drawable.ic_toolbar_back,
    )?.mutate()
    navigationIcon?.setTint(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
    setNavigationOnClickListener { onNavigateUp() }

    menu.clear()
    if (actionLabel != null && onAction != null) {
        menu.add(actionLabel).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        setOnMenuItemClickListener {
            onAction()
            true
        }
    } else {
        setOnMenuItemClickListener(null)
    }
}
