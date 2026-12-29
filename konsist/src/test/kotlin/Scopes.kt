package architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.container.KoScope

// external/ holds vendored builds, which follow their own upstream's conventions.
private fun KoScope.ownCode(): KoScope = slice { !it.projectPath.removePrefix("/").startsWith("external/") }

internal fun productionScope(): KoScope = Konsist.scopeFromProduction().ownCode()

internal fun testScope(): KoScope = Konsist.scopeFromTest().ownCode()
