package com.cozooo.dlc_manager.platform

import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent

object DlcTextCompat {
    @JvmStatic
    fun literal(value: String): MutableComponent {
        //? if >=1.19.2 {
        return Component.literal(value)
        //?} else {
        //return net.minecraft.network.chat.TextComponent(value)
        //?}
    }

    @JvmStatic
    fun translatable(key: String, vararg args: Any?): MutableComponent {
        //? if >=1.19.2 {
        return Component.translatable(key, *args.map { it ?: "" }.toTypedArray())
        //?} else {
        //return net.minecraft.network.chat.TranslatableComponent(key, *args)
        //?}
    }

    @JvmStatic
    fun empty(): MutableComponent = literal("")
}
