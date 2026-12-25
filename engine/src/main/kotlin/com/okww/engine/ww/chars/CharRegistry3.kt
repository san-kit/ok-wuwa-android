package com.okww.engine.ww.chars

/** Character classes ported in set 3, keyed by the Python class name used in CharFactory's table. */
internal object CharRegistry3 {
    fun register(m: MutableMap<String, CharClass>) {
        m["Phoebe"] = CharClass(Phoebe::class.java, ::Phoebe)
        m["Phrolova"] = CharClass(Phrolova::class.java, ::Phrolova)
        m["Qingxiao"] = CharClass(Qingxiao::class.java, ::Qingxiao)
        m["Qiuyuan"] = CharClass(Qiuyuan::class.java, ::Qiuyuan)
        m["Rebecca"] = CharClass(Rebecca::class.java, ::Rebecca)
        m["Roccia"] = CharClass(Roccia::class.java, ::Roccia)
        m["Rover"] = CharClass(Rover::class.java, ::Rover)
        m["Sanhua"] = CharClass(Sanhua::class.java, ::Sanhua)
        m["ShoreKeeper"] = CharClass(ShoreKeeper::class.java, ::ShoreKeeper)
        m["Suisui"] = CharClass(Suisui::class.java, ::Suisui)
        m["Suoming"] = CharClass(Suoming::class.java, ::Suoming)
        m["Taoqi"] = CharClass(Taoqi::class.java, ::Taoqi)
        m["Verina"] = CharClass(Verina::class.java, ::Verina)
        m["Xiangliyao"] = CharClass(Xiangliyao::class.java, ::Xiangliyao)
        m["Xigelika"] = CharClass(Xigelika::class.java, ::Xigelika)
        m["YangYangSp"] = CharClass(YangYangSp::class.java, ::YangYangSp)
        m["Yangyang"] = CharClass(Yangyang::class.java, ::Yangyang)
        m["Yinlin"] = CharClass(Yinlin::class.java, ::Yinlin)
        m["Youhu"] = CharClass(Youhu::class.java, ::Youhu)
        m["Yuanwu"] = CharClass(Yuanwu::class.java, ::Yuanwu)
        m["Zani"] = CharClass(Zani::class.java, ::Zani)
        m["Zhezhi"] = CharClass(Zhezhi::class.java, ::Zhezhi)
    }
}
