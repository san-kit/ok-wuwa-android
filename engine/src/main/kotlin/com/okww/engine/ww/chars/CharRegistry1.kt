package com.okww.engine.ww.chars

/** Character classes ported in batch 1, keyed by the Python class name used in CharFactory's table. */
internal object CharRegistry1 {
    fun register(m: MutableMap<String, CharClass>) {
        m["Aalto"] = CharClass(Aalto::class.java, ::Aalto)
        m["Aemeath"] = CharClass(Aemeath::class.java, ::Aemeath)
        m["Anna"] = CharClass(Anna::class.java, ::Anna)
        m["Augusta"] = CharClass(Augusta::class.java, ::Augusta)
        m["Baizhi"] = CharClass(Baizhi::class.java, ::Baizhi)
        m["Brant"] = CharClass(Brant::class.java, ::Brant)
        m["Calcharo"] = CharClass(Calcharo::class.java, ::Calcharo)
        m["Camellya"] = CharClass(Camellya::class.java, ::Camellya)
        m["Cantarella"] = CharClass(Cantarella::class.java, ::Cantarella)
        m["Carlotta"] = CharClass(Carlotta::class.java, ::Carlotta)
        m["Cartethyia"] = CharClass(Cartethyia::class.java, ::Cartethyia)
        m["Changli"] = CharClass(Changli::class.java, ::Changli)
        m["Chisa"] = CharClass(Chisa::class.java, ::Chisa)
        m["Chixia"] = CharClass(Chixia::class.java, ::Chixia)
        m["Ciaccona"] = CharClass(Ciaccona::class.java, ::Ciaccona)
        m["Danjin"] = CharClass(Danjin::class.java, ::Danjin)
        m["Denia"] = CharClass(Denia::class.java, ::Denia)
    }
}
