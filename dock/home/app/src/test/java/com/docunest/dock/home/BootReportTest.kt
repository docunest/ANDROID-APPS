package com.docunest.dock.home

import org.junit.Assert.assertEquals
import org.junit.Test

class BootReportTest {
    @Test fun slowestInitCommands() {
        val d = "[    3.1] init: Command 'mount_all /vendor/etc/fstab.qcom --early' action=early-fs (/vendor/etc/init/hw/init.qcom.rc:420) took 1203ms and succeeded\n" +
            "[    4.0] init: Command 'write /sys/x 1' action=boot took 52ms and succeeded\n" +
            "[    5.0] init: Command 'exec - system -- /system/bin/sh /system/bin/init_wits_factory.sh' action=boot took 2500ms and succeeded\n"
        assertEquals(listOf("exec - system -- /system/bin/sh /system/bin/init_wits_factory.sh 2.5 s", "mount_all /vendor/etc/fstab.qcom --early 1.2 s"), BootTrace.slowInit(d))
    }

    @Test fun slowestSystemServices() {
        val l = "   9.5  900  900 D SystemServerTiming: StartPackageManagerService took to complete: 3456ms\n" +
            "   9.9  900  900 D SystemServerTiming: StartWifi took to complete: 120ms\n  10.1  900  930 D SystemServerTimingAsync: SecondaryZygotePreload took to complete: 800ms\n"
        assertEquals(listOf("StartPackageManagerService 3.5 s", "SecondaryZygotePreload 0.8 s"), BootTrace.slowServices(l))
    }

    @Test fun appsStartedDuringTheBoot() {
        val e = "   18.203  1343  1435 I am_proc_start: [0,2305,10063,com.wits.pms,service,{com.wits.pms/X}]\n" +
            "   45.000  1343  1435 I am_proc_start: [0,2400,10070,com.waze,activity,{com.waze/Y}]\n   20.100  515 515 I wm_boot_animation_done: 20100\n"
        assertEquals(listOf("com.wits.pms (service) 18.2 s"), BootTrace.appsStarted(e, 20.1))
        assertEquals(20.1, BootTrace.animationDone(e)!!, 0.001)
    }

    @Test fun servicesInOrder() {
        val p = "[ro.boottime.zygote]: [6100000000]\n[ro.boottime.gnss_service]: [6358789007]\n[ro.boottime.ueventd]: [2100000000]\n"
        assertEquals(listOf("ueventd" to 2100L, "zygote" to 6100L, "gnss_service" to 6358L), BootTrace.services(p))
    }

    @Test fun kernelSilences() {
        val d = "[    0.000000] Booting Linux\n[    1.200000] mmc0: new HS400 card\n[    5.300000] init: init second stage started!\n[    5.400000] x\n"
        assertEquals(listOf("4.1 s before 5.3 s: init: init second stage started!", "1.2 s before 1.2 s: mmc0: new HS400 card"), BootTrace.gaps(d))
    }

    @Test fun bootchartCpu() {
        val ps = "100\n1 (init) S 0 0 0 0 -1 0 0 0 0 0 10 5 0 0 20 0 1 0 1 0\n\n2000\n" +
            "1 (init) S 0 0 0 0 -1 0 0 0 0 0 30 10 0 0 20 0 1 0 1 0\n900 (system_server) S 1 0 0 0 -1 0 0 0 0 0 250 70 0 0 20 0 1 0 610 0\n"
        assertEquals(listOf("system_server 3.2 s CPU (started 6.1 s)", "init 0.4 s CPU (started 0.0 s)"), BootTrace.cpuHogs(ps))
    }

    @Test fun kernelSilencesThroughColourCodesAndWithoutAuditNoise() {
        val e = "\u001B"
        val d = "$e[32m[    1.000000] $e[0mmmc0: ready\n$e[32m[    4.000000] $e[33minit$e[0m: second stage\n[    6.000000] audit: audit_lost=5\n[    6.500000] x\n"
        assertEquals(listOf("3.0 s before 4.0 s: init: second stage", "2.5 s before 6.5 s: x"), BootTrace.gaps(d))
    }

    @Test fun androidsTopEvery3s() {
        val frame = { a: String -> "Tasks: 400 total,   2 running\n  Mem:  3.6G total\n800%cpu 600%user\n  PID %CPU NAME\n$a\n" }
        val top = frame("1347 50.0 system_server") + frame("1347 180 system_server\n 4769 95.5 com.waze\n 22 3.0 kworker/0:1") + frame(" 4769 120 com.waze")
        assertEquals(listOf("top at ~24 s: system_server 180 %, com.waze 96 %", "top at ~27 s: com.waze 120 %"), BootTrace.topFrames(top, 21.0))
    }
}
