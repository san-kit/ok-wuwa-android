package com.okww.engine.ww.chars

/** Character classes of port batch 2, keyed by the Python class name used in CharFactory's table. */
internal object CharRegistry2 {
    fun register(m: MutableMap<String, CharClass>) {
        m["Douling"] = CharClass(Douling::class.java, ::Douling)
        m["Encore"] = CharClass(Encore::class.java, ::Encore)
        m["Galbrena"] = CharClass(Galbrena::class.java, ::Galbrena)
        m["Hiyuki"] = CharClass(Hiyuki::class.java, ::Hiyuki)
        m["Hsin"] = CharClass(Hsin::class.java, ::Hsin)
        m["Iuno"] = CharClass(Iuno::class.java, ::Iuno)
        m["Jianxin"] = CharClass(Jianxin::class.java, ::Jianxin)
        m["JingRan"] = CharClass(JingRan::class.java, ::JingRan)
        m["Jinhsi"] = CharClass(Jinhsi::class.java, ::Jinhsi)
        m["Jiyan"] = CharClass(Jiyan::class.java, ::Jiyan)
        m["Lily"] = CharClass(Lily::class.java, ::Lily)
        m["Lingyang"] = CharClass(Lingyang::class.java, ::Lingyang)
        m["Linnai"] = CharClass(Linnai::class.java, ::Linnai)
        m["Lucilla"] = CharClass(Lucilla::class.java, ::Lucilla)
        m["Lucy"] = CharClass(Lucy::class.java, ::Lucy)
        m["Luhesi"] = CharClass(Luhesi::class.java, ::Luhesi)
        m["Lumi"] = CharClass(Lumi::class.java, ::Lumi)
        m["Lupa"] = CharClass(Lupa::class.java, ::Lupa)
        m["Mornye"] = CharClass(Mornye::class.java, ::Mornye)
        m["Mortefi"] = CharClass(Mortefi::class.java, ::Mortefi)
    }
}
