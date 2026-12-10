package com.lokalapps.sdk.core.producer.abifixture

// What AndroidAbiFiltersTest dumps: this package's compiled classes, standing in for a module's.

annotation class ModuleOnly

annotation class Published

class Plain { fun call() = Unit }

@ModuleOnly class Marked { fun call() = Unit }

@Published class Shown { fun call() = Unit }

class Half {
    fun kept() = Unit
    @ModuleOnly fun left() = Unit
}
