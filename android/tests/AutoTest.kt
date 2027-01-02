package org.lightlink.portal

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private val autoZone: ZoneId = ZoneId.of("Asia/Shanghai")

private fun autoAt(
    day: LocalDate,
    hour: Int,
    minute: Int,
    second: Int = 0,
    nano: Int = 0
): ZonedDateTime =
    ZonedDateTime.of(day.year, day.monthValue, day.dayOfMonth, hour, minute, second, nano, autoZone)

fun autoTests() {
    val monday = LocalDate.of(2027, 1, 4)
    val saturday = LocalDate.of(2027, 1, 2)
    check(monday.dayOfWeek == DayOfWeek.MONDAY)
    check(saturday.dayOfWeek == DayOfWeek.SATURDAY)
    val days = (0L..4L).map { monday.plusDays(it) } +
        listOf(saturday, saturday.plusDays(1))

    val prefixes = setOf("10.42", "10.43")
    val expectedDns = "10.42.7.53"
    val dns = setOf(expectedDns, "223.5.5.5")

    // campusSignals: positive cases
    check(campusSignals("10.42.7.23", prefixes, "10.42.7.1", dns, expectedDns)) {
        "matching 10.x prefix, gateway and internal expected DNS should succeed"
    }
    check(campusSignals("10.42.7.23", prefixes, "10.42.99.1", dns, expectedDns)) {
        "gateway only has to share the first two octets"
    }
    check(campusSignals("10.43.3.4", prefixes, "10.43.3.254", setOf("10.43.3.53"), "10.43.3.53")) {
        "every configured 10.x prefix should work"
    }
    check(campusSignals("10.42.0.9", setOf("10.42"), "10.42.0.254", setOf("10.42.0.53"), "10.42.0.53")) {
        "expected DNS can be one of several configured DNS entries"
    }

    // campusSignals: non-campus networks and invalid addresses
    check(!campusSignals("192.168.1.10", prefixes, "192.168.1.1", setOf("192.168.1.53"), "192.168.1.53")) {
        "192.168 networks are not campus 10.x networks"
    }
    check(!campusSignals("172.16.1.10", prefixes, "172.16.1.1", setOf("172.16.1.53"), "172.16.1.53")) {
        "172.16 networks are not campus 10.x networks"
    }
    check(!campusSignals("192.168.1.10", setOf("192.168"), "192.168.1.1", setOf("192.168.1.53"), "192.168.1.53")) {
        "a non-10 prefix in the set must not make a non-10 address valid"
    }
    check(!campusSignals("10.44.1.10", prefixes, "10.44.1.1", setOf("10.44.1.53"), "10.44.1.53")) {
        "unconfigured 10.x prefix must not match"
    }
    check(!campusSignals("10.42.1.10", emptySet(), "10.42.1.1", setOf("10.42.1.53"), "10.42.1.53")) {
        "empty prefix set must not match"
    }
    for (badIp in listOf("10.42.1", "10.42.1.256", "10.42.01.5", "10.42.1.10/24", "::ffff:10.42.1.10", "")) {
        check(!campusSignals(badIp, prefixes, "10.42.1.1", setOf(expectedDns), expectedDns)) {
            "invalid IPv4 address must not match: $badIp"
        }
    }

    // campusSignals: gateway constraints
    check(!campusSignals("10.42.7.23", prefixes, "10.42.7.23", dns, expectedDns)) {
        "gateway must not equal the local address"
    }
    check(!campusSignals("10.42.7.23", prefixes, "10.43.7.1", dns, expectedDns)) {
        "gateway must share the local address's first two octets"
    }
    check(!campusSignals("10.42.7.23", prefixes, "192.168.7.1", dns, expectedDns)) {
        "gateway outside the 10.x campus network must not match"
    }
    for (badGateway in listOf("10.42.7", "10.42.7.256", "")) {
        check(!campusSignals("10.42.7.23", prefixes, badGateway, dns, expectedDns)) {
            "invalid gateway address must not match: $badGateway"
        }
    }

    // campusSignals: DNS constraints
    check(!campusSignals("10.42.7.23", prefixes, "10.42.7.1", emptySet(), expectedDns)) {
        "DNS set must contain expected DNS"
    }
    check(!campusSignals("10.42.7.23", prefixes, "10.42.7.1", setOf("10.42.7.54"), expectedDns)) {
        "a different DNS entry must not satisfy expected DNS"
    }
    check(!campusSignals("10.42.7.23", prefixes, "10.42.7.1", setOf("223.5.5.5"), "223.5.5.5")) {
        "a public DNS address is not an internal expected DNS"
    }
    check(!campusSignals("10.42.7.23", prefixes, "10.42.7.1", setOf(""), "")) {
        "an empty expected DNS must not count"
    }
    check(!campusSignals("10.42.7.23", prefixes, "10.42.7.1", setOf("not-an-ip"), "not-an-ip")) {
        "a malformed expected DNS must not count as internal"
    }

    // quiet: [22:00:00, 22:02:40) in Beijing time on workdays and weekends
    for (day in days) {
        check(!quiet(autoAt(day, 21, 59, 59, 999_999_999))) {
            "quiet starts at 22:00:00 inclusive: $day"
        }
        check(quiet(autoAt(day, 22, 0, 0))) {
            "quiet at its inclusive start: $day"
        }
        check(quiet(autoAt(day, 22, 1, 30))) {
            "quiet in its middle: $day"
        }
        check(quiet(autoAt(day, 22, 2, 39, 999_999_999))) {
            "quiet just before its exclusive end: $day"
        }
        check(!quiet(autoAt(day, 22, 2, 40))) {
            "quiet ends at 22:02:40 exclusive: $day"
        }
        check(!quiet(autoAt(day, 22, 3, 0))) {
            "quiet must not extend past 22:02:40: $day"
        }
        for ((h, m) in listOf(0 to 0, 0 to 5, 0 to 7, 0 to 13, 23 to 40, 23 to 57, 23 to 59)) {
            check(!quiet(autoAt(day, h, m, 0))) {
                "quiet must not reactivate old late-night or 00:00 slots: $day $h:$m"
            }
        }
    }

    // fast: [22:02:40, 22:06:00) and recovered != night(t)
    for (day in days) {
        val before = autoAt(day, 22, 2, 39, 999_999_999)
        val start = autoAt(day, 22, 2, 40)
        val inside = autoAt(day, 22, 4, 0)
        val last = autoAt(day, 22, 5, 59, 999_999_999)
        val end = autoAt(day, 22, 6, 0)
        val currentNight = night(inside)

        check(!fast(before, null)) {
            "fast must not start before 22:02:40: $day"
        }
        check(fast(start, null)) {
            "fast starts at 22:02:40 inclusive: $day"
        }
        check(fast(inside, null)) {
            "fast with no recovery marker: $day"
        }
        check(fast(last, null)) {
            "fast just before its exclusive end: $day"
        }
        check(!fast(end, null)) {
            "fast ends at 22:06:00 exclusive: $day"
        }
        check(!fast(end, day.minusDays(1).toString())) {
            "fast must be false after its window even with another recovery marker: $day"
        }

        check(!fast(start, night(start))) {
            "fast must not be active after recovering this night: $day"
        }
        check(!fast(inside, currentNight)) {
            "recovery for the current night suppresses fast: $day"
        }
        check(fast(inside, day.minusDays(1).toString())) {
            "a recovery marker from another night does not suppress fast: $day"
        }
        check(fast(inside, "")) {
            "empty recovery marker is not equal to night(t): $day"
        }

        check(!quiet(start) && fast(start, null)) {
            "quiet must hand off to fast at 22:02:40 without overlap: $day"
        }
        check(quiet(before) && !fast(before, null)) {
            "fast must not overlap quiet before 22:02:40: $day"
        }

        // Old beta02 fast windows must no longer activate fast().
        for ((h, m, s, n) in listOf(
            listOf(23, 40, 0, 0),
            listOf(23, 47, 0, 0),
            listOf(23, 57, 0, 0),
            listOf(23, 59, 59, 999_999_999),
            listOf(0, 0, 0, 0),
            listOf(0, 5, 59, 999_999_999),
            listOf(0, 6, 0, 0),
            listOf(0, 7, 0, 0),
            listOf(0, 13, 59, 999_999_999),
            listOf(0, 14, 0, 0)
        )) {
            check(!fast(autoAt(day, h, m, s, n), null)) {
                "old 23:40/23:57/00:00-00:13 fast window must be off: $day $h:$m:$s"
            }
        }
    }
}

fun backoffTests() {
    val day = LocalDate.of(2025, 2, 15)
    fun at(hour: Int, minute: Int, second: Int = 0, nano: Int = 0) =
        autoAt(day, hour, minute, second, nano)

    val quietStart = at(22, 0)
    check(untilWindow(quietStart) == 160000L)
    check(nextCheckDelayMs(quietStart, true, true, false, null, 0, 0) == 160000L)
    val quietLast = at(22, 2, 39, 999_999_999)
    check(nextCheckDelayMs(quietLast, true, true, false, null, 0, 0) == 1L)

    val fastStart = at(22, 2, 40)
    check(nextCheckDelayMs(fastStart, true, true, false, null, 0, 0) == 12000L)
    check(nextCheckDelayMs(fastStart, true, true, true, null, 5, 0) == 12000L)
    check(nextCheckDelayMs(fastStart, false, true, false, null, 0, 0) == 12000L)
    check(nextCheckDelayMs(fastStart, true, true, false, night(fastStart), 0, 0) == 600000L)

    val fastEnd = at(22, 6)
    check(nextCheckDelayMs(fastEnd, true, true, false, null, 0, 0) == 600000L)
    check(nextCheckDelayMs(fastEnd, false, true, false, null, 0, 0) == 1800000L)

    val daytime = at(12, 0)
    check(nextCheckDelayMs(daytime, true, false, false, null, 0, 0) == 1800000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 1, 0) == 20000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 2, 0) == 40000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 3, 0) == 80000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 4, 0) == 160000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 5, 0) == 300000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 99, 0) == 300000L)

    val now = daytime.toInstant().toEpochMilli()
    check(nextCheckDelayMs(daytime, true, true, true, null, 3, now + 90000L) == 90000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 3, now + 20000L) == 20000L)
    check(nextCheckDelayMs(daytime, true, true, true, null, 2, now - 1L) == 40000L)

    val beforeQuiet = at(21, 59, 30)
    check(untilWindow(beforeQuiet) == 30000L)
    check(nextCheckDelayMs(beforeQuiet, true, true, false, null, 0, 0) == 30000L)
}

fun weakNetworkTests() {
    val w=WeakRecoveryWindow()
    check(w.remaining(1000)==0L)
    w.connected(1000)
    check(w.remaining(1000)==60000L)
    w.connected(2000);check(w.remaining(2000)==59000L)
    check(w.remaining(61000)==0L)
    w.connected(62000);check(w.remaining(62000)==0L)
    w.connected(121000);check(w.remaining(121000)==60000L)
    w.confirmedOnline();w.connected(122000);check(w.remaining(122000)==60000L)
    w.abandoned();check(w.remaining(123000)==0L)
    check(recoveryDelayMs(40000,60000,true,true)==8000L)
    check(recoveryDelayMs(40000,7000,true,true)==40000L)
    check(recoveryDelayMs(40000,60000,false,true)==40000L)
    check(recoveryDelayMs(90000,60000,true,false)==90000L)
    val r=RecoveryTracker()
    check(!r.interrupted(0) && r.recovered(100)==null)
    check(r.interrupted(200) && !r.interrupted(300) && r.recovered(12200)==12000L)
    check(r.recovered(15000)==null);check(r.interrupted(16000))
    r.abandon();check(r.recovered(18000)==null)
    for (page in Page.entries) {
        check(probeAction(false,true,page)==ProbeAction.STOP)
        check(probeAction(true,true,page)==ProbeAction.ONLINE)
    }
    check(probeAction(true,false)==ProbeAction.PORTAL)
    check(probeAction(true,false,Page.LOGIN)==ProbeAction.LOGIN)
    check(probeAction(true,false,Page.BAD)==ProbeAction.BAD)
    check(probeAction(true,false,Page.RESTRICTED)==ProbeAction.RESTRICTED)
    check(probeAction(true,false,Page.ONLINE)==ProbeAction.WAIT)
    check(probeAction(true,false,Page.UNKNOWN)==ProbeAction.WAIT)
    val cleaned=safeLogEvent("检测 10.99.2.3 02:00:00:00:00:00 password=fake upass=demo https://test.invalid/a")
    check("fake" !in cleaned && "demo" !in cleaned && "10.99.2.3" !in cleaned && "02:00:00" !in cleaned && "test.invalid" !in cleaned)
    check(safeLogEvent("a\nb").length==3)
    check(safeLogEvent("x".repeat(300)).length==240)
    println("Weak network tests OK: bounded recovery, outage observations, verified-online portal bypass, log redaction")
}
