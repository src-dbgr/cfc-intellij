package io.github.srcdbgr.cfc.ui

import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.COLUMNS_SHORT
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.toNullableProperty
import com.intellij.ui.dsl.listCellRenderer.textListCellRenderer
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.fields.ExpandableTextField
import com.intellij.openapi.ui.ComboBox
import io.github.srcdbgr.cfc.CfcBundle
import io.github.srcdbgr.cfc.client.model.CfcFormat
import io.github.srcdbgr.cfc.context.ListText
import io.github.srcdbgr.cfc.context.SizeText
import io.github.srcdbgr.cfc.context.TokenText
import io.github.srcdbgr.cfc.presentation.FormatNames
import kotlin.reflect.KMutableProperty0

/*
 * The kinds of field the settings page and the tool window share: each is defined here once, with
 * its conversion between what is typed and what is held, and its validation.
 */

/** A field for a size (`512K`, `8M`); empty is [whenEmpty]. Invalid text is refused when it is typed and when it is applied. */
fun Row.sizeField(get: () -> Long, set: (Long) -> Unit, whenEmpty: Long = 0): Cell<JBTextField> {
    fun error(text: String): ValidationInfo? =
        if (text.isBlank() || SizeText.parse(text) != null) null else ValidationInfo(CfcBundle.message("validation.size"))
    return textField()
        .columns(COLUMNS_SHORT)
        .bindText({ get().takeIf { it != whenEmpty }?.let(SizeText::format).orEmpty() }, { set(SizeText.parse(it) ?: whenEmpty) })
        .validationOnInput { error(it.text) }
        .validationOnApply { error(it.text) }
}

/** A field for a number of tokens (`100k`, `1M`); empty, or 0, is none. Invalid text is refused when it is typed and when it is applied. */
fun Row.tokenField(get: () -> Long?, set: (Long?) -> Unit): Cell<JBTextField> {
    fun error(text: String): ValidationInfo? =
        if (text.isBlank() || TokenText.parse(text) != null) null else ValidationInfo(CfcBundle.message("validation.tokens"))
    return textField()
        .columns(COLUMNS_SHORT)
        .bindText({ get()?.let(TokenText::format).orEmpty() }, { set(TokenText.parse(it)?.takeIf { tokens -> tokens > 0 }) })
        .validationOnInput { error(it.text) }
        .validationOnApply { error(it.text) }
}

/** A field for a list of patterns or extensions, separated by commas; it expands to one item per line. */
fun Row.listField(get: () -> List<String>, set: (List<String>) -> Unit): Cell<ExpandableTextField> =
    expandableTextField({ ListText.parse(it).toMutableList() }, ListText::format)
        .bindText({ ListText.format(get()) }, { set(ListText.parse(it)) })

/** A combo box of the formats, by their names. */
fun Row.formatComboBox(property: KMutableProperty0<CfcFormat>): Cell<ComboBox<CfcFormat>> =
    comboBox(CfcFormat.entries, textListCellRenderer<CfcFormat?> { format -> format?.let(FormatNames::of) })
        .bindItem(property.toNullableProperty())
