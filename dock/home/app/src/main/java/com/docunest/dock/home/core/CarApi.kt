package com.docunest.dock.home.core

/**
 * What Car home's test page ("Car modes", owner 2026-12-23) may ask of the unit's own service (`wits_pms`; docs/CAR-SIGNALS.md).
 * A fixed list: no shutdown (118, 201), controller reboot (202), saving and rebooting (125), firmware, logo, raw messages
 * (124, 200, 300, 699, 700), and no settings that can leave the screen or the iDrive unusable (display, protocol, camera, backlight).
 */
object CarApi {
    private const val ONE = "service call wits_pms 1 s16 '\\{\"command\":1,\"subCommand\":"
    private val ALLOWED = listOf(
        // Mute, volume, media, FM, navigation, voice, settings, screen on/off, home, back, phone; BMW/Android screen, AUX, DTV, Bluetooth, DVR, front camera.
        Regex(ONE + "(10[0-9]|11[0-7]|119|12[01]|60[125679]|610)\\}'"),
        // A source, 0-14.
        Regex(ONE + "604,\"jsonArg\":\"([0-9]|1[0-4])\"\\}'"),
        // One press of a climate button.
        Regex(ONE + "612,\"jsonArg\":\"(\\d{1,3}),(\\d{1,3})\"\\}'"),
        Regex("service call wits_pms 12 s16 (CarAuxIndex1|CarAuxIndex2|CarAux_Operate|CarAux_auto_method|AUX_Type|AMP_Type|EQ_mode|" +
            "Bass_value|Middle_value|Treble_value|Android_media_vol|Android_phone_vol|Car_phone_vol|Car_navi_vol|ReversingMuteSelect) i32 \\d{1,2}"),
    )

    fun allowed(cmd: String) = ALLOWED.any { it.matches(cmd) }

    /** Everything the unit tells, in one go: "name reply" lines, the chosen settings, then the car's big status. Changes nothing. */
    const val READ = "for k in systemMode lastMode acc ccd ill epb callStatus screenSwitch mcu_volume_level; do echo \"i \$k \$(service call wits_pms 8 s16 \$k)\"; done; " +
        "for k in isConnected isPlayingMusic btSwitch mcu_volume_mute; do echo \"b \$k \$(service call wits_pms 7 s16 \$k)\"; done; " +
        "for k in CarAuxIndex1 CarAuxIndex2 CarAux_Operate CarAux_auto_method AUX_Type AMP_Type EQ_mode Bass_value Middle_value Treble_value " +
        "Android_media_vol Android_phone_vol Car_phone_vol Car_navi_vol ReversingMuteSelect; do echo \"s \$k \$(service call wits_pms 10 s16 \$k)\"; done; " +
        "echo mcuJson; service call wits_pms 9 s16 mcuJson"
}
