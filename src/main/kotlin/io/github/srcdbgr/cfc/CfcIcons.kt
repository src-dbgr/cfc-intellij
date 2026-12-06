package io.github.srcdbgr.cfc

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/** The icons of the plugin; each has a variant for dark themes beside it (`*_dark.svg`). */
object CfcIcons {
    /** 16x16, for menus. */
    @JvmField
    val Action: Icon = IconLoader.getIcon("/icons/cfc.svg", CfcIcons::class.java)

    /** 13x13 (and 20x20 for the new UI), for the tool window stripe. */
    @JvmField
    val ToolWindow: Icon = IconLoader.getIcon("/icons/toolWindow.svg", CfcIcons::class.java)
}
