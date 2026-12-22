package com.tamimarafat.ferngeist.feature.chat.genui

import com.openui.compose.OpenUILibrary

/**
 * The component catalogue a `openui` fence is parsed against and drawn with.
 *
 * openui-ksp generates one `<Name>Component` handle per declaration in `GenUiComponents.kt`; this is
 * the one place they are registered. The hint (`genui_hint.md`) names the same components and props,
 * and a test holds the two together. A library mistake (a duplicate name, an unknown root) throws on
 * first use, so a broken catalogue fails the tests rather than a transcript.
 */
internal object ChatGenUiLibrary {
    val library: OpenUILibrary by lazy {
        OpenUILibrary(
            root = CardComponent,
            components =
                listOf(
                    CardComponent,
                    TextComponent,
                    ChartComponent,
                    ArchMapComponent,
                    SuggestedRepliesComponent,
                ),
        )
    }
}
