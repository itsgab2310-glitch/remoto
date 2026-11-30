package app.remoto.protocol.firetv

/** Real-looking `getevent` listings and key layout files of a Fire TV Stick. */
internal object InputSamples {
    const val REMOTE = "/dev/input/event4"
    const val KEYBOARD = "/dev/input/event5"
    const val REMOTE_LAYOUT = "/system/usr/keylayout/Vendor_1949_Product_0404.kl"

    /**
     * `getevent -i` (numeric codes): a touch panel (no keys), a GPIO keypad with only power/volume, the Bluetooth
     * Fire TV remote, a virtual keyboard and an air mouse.
     */
    val GETEVENT_I = """
        add device 1: /dev/input/event0
          bus:      0018
          vendor    0000
          product   0000
          version   0000
          name:     "mtk-tpd"
          location: ""
          id:       ""
          version:  1.0.1
          events:
            KEY (0001): 008b  009e  00ac  014a
            ABS (0003): 0000  : value 0, min 0, max 1919, fuzz 0, flat 0, resolution 0
                        0001  : value 0, min 0, max 1079, fuzz 0, flat 0, resolution 0
                        0035  : value 0, min 0, max 1919, fuzz 0, flat 0, resolution 0
                        0036  : value 0, min 0, max 1079, fuzz 0, flat 0, resolution 0
          input props:
            INPUT_PROP_DIRECT
        add device 2: /dev/input/event1
          bus:      0019
          vendor    0001
          product   0001
          version   0100
          name:     "mtk-kpd"
          location: ""
          id:       ""
          version:  1.0.1
          events:
            KEY (0001): 0072  0073  0074
          input props:
            <none>
        could not get driver version for /dev/input/mice, Not a typewriter
        add device 3: /dev/input/event4
          bus:      0005
          vendor    1949
          product   0404
          version   0001
          name:     "Amazon Fire TV Remote"
          location: "fc:a6:67:00:00:01"
          id:       "a0:b1:c2:d3:e4:f5"
          version:  1.0.1
          events:
            KEY (0001): 0066  0067  0069  006a  006c  0071  0072  0073
                        008b  009e  00a4  00a8  00ac  00d0  0161  0246
            MSC (0004): 0004
            LED (0011): 0000
            REP (0014): 0000  0001
          input props:
            <none>
        add device 4: /dev/input/event5
          bus:      0006
          vendor    0000
          product   0000
          version   0000
          name:     "Virtual Keyboard"
          location: ""
          id:       ""
          version:  1.0.1
          events:
            KEY (0001): 0001  0002  0003  0004  0005  0006  0007  0008
                        0009  000a  000b  000e  000f  0010  001c  001e
                        0039  0066  0067  0069  006a  006c  006f  0071
                        0072  0073  008b  009e  00a3  00a4  00a5  00a6
                        00a8  00ac  00c8  00c9  00d0  00d9  0160  0161
          input props:
            <none>
        add device 5: /dev/input/event6
          bus:      0005
          vendor    0a5c
          product   4502
          version   0111
          name:     "BT Air Mouse"
          location: ""
          id:       ""
          version:  1.0.1
          events:
            KEY (0001): 0067  0069  006a  006c  0110  0111  0161
            REL (0002): 0000  0001  0008
          input props:
            <none>
    """.trimIndent()

    /** `getevent -lp` (labels) of a Fire TV Stick whose remote reports itself as "AR". */
    val GETEVENT_LP = """
        add device 1: /dev/input/event2
          name:     "AR"
          events:
            KEY (0001): KEY_HOME              KEY_UP                KEY_LEFT              KEY_RIGHT
                        KEY_DOWN              KEY_MENU              KEY_BACK              KEY_PLAYPAUSE
                        KEY_REWIND            KEY_HOMEPAGE          KEY_FASTFORWARD       KEY_SELECT
                        00f7
            MSC (0004): MSC_SCAN
          input props:
            <none>
        add device 2: /dev/input/event0
          name:     "accelerometer"
          events:
            ABS (0003): ABS_X                 : value 0, min -32768, max 32767, fuzz 0, flat 0, resolution 0
                        ABS_Y                 : value 0, min -32768, max 32767, fuzz 0, flat 0, resolution 0
          input props:
            <none>
    """.trimIndent()

    /** The Fire TV remote's own layout: select is scan code 353; 28 is listed but the remote does not declare it. */
    val REMOTE_KL = """
        # Copyright (C) 2015 Amazon.com, Inc.
        # Amazon Fire TV remote (Bluetooth LE)

        key 28    DPAD_CENTER
        key 102   HOME
        key 103   DPAD_UP
        key 105   DPAD_LEFT
        key 106   DPAD_RIGHT
        key 108   DPAD_DOWN
        key 113   VOLUME_MUTE
        key 114   VOLUME_DOWN
        key 115   VOLUME_UP
        key 139   MENU
        key 158   BACK
        key 164   MEDIA_PLAY_PAUSE
        key 168   MEDIA_REWIND
        key 172   HOME
        key 208   MEDIA_FAST_FORWARD
        key 353   DPAD_CENTER
        key 582   SEARCH            WAKE
        key 0x2f1 SETTINGS          FUNCTION

        key usage 0x000c0221 SEARCH
        key usage 0x000c0040 MENU
        led 0x00 CAPS_LOCK
    """.trimIndent()

    /** Probe output: the remote is writable and has its vendor layout; the keyboard is not writable. */
    val PROBE_OUTPUT = "remoto:dev $REMOTE\nremoto:writable\nremoto:kl $REMOTE_LAYOUT\n$REMOTE_KL\n\n" +
        "remoto:dev $KEYBOARD\nremoto:kl /system/usr/keylayout/Generic.kl\nkey 103 DPAD_UP\n\n"
}
