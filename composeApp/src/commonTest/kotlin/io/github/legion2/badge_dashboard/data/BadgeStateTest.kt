package io.github.legion2.badge_dashboard.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the app says the badge shows, for every case the user has to tell apart. */
class BadgeStateTest {
    private val ball = KnownProgram("p-ball", "Ball", 0xAAAA0001u)
    private val snake = KnownProgram("p-snake", "Snake", 0xBBBB0002u)

    private val connected =
        BadgeFacts(
            chosen = true,
            connected = true,
            framesGoing = false,
            dashboard = "Badge Program",
            dashboardProgram = "Ball",
            report = BadgeReport.Line(stage = 3, crc = ball.crc),
            sent = SentProgram(ball.id, "Ball", "aaaa0001"),
            library = listOf(ball, snake),
        )

    @Test
    fun withoutABadgeNothingIsClaimed() {
        assertEquals(BadgeShows.NoBadgeChosen, badgeShows(connected.copy(chosen = false, connected = false)))
        assertEquals("No badge selected", BadgeShows.NoBadgeChosen.title())
    }

    @Test
    fun aLostConnectionSaysSoWhateverWasPressedBefore() {
        // Frames went out a moment ago and the last report said running: neither is known any more
        val shows = badgeShows(connected.copy(connected = false, framesGoing = true))
        assertEquals(BadgeShows.NotConnected, shows)
        assertEquals("Not connected", shows.title())
        assertEquals("The badge is out of reach or switched off. What it shows cannot be known from here.", shows.detail())
        assertNull(shows.kept)
    }

    @Test
    fun theBadgesOwnReportSaysWhichProgramRunsOnIt() {
        val shows = assertIs<BadgeShows.Running>(badgeShows(connected))
        assertEquals(ProgramOnBadge(ball.id, "Ball", ball.crc), shows.program)
        assertEquals("Running on the badge", shows.title())
        assertEquals("The badge runs \"Ball\" itself, without this app. If someone switched animations with its button, the app cannot see that.", shows.detail())
    }

    @Test
    fun framesGoingOutCountBeforeTheReportBecauseTheBadgeShowsThem() {
        val shows = assertIs<BadgeShows.Streaming>(badgeShows(connected.copy(framesGoing = true, report = BadgeReport.Line(3, snake.crc), sent = null)))
        assertEquals("Streaming from this app", shows.title())
        assertEquals(
            "The badge shows \"Ball\" as frames sent by the \"Badge Program\" dashboard over Bluetooth, which can skip frames. " +
                "Its own program, \"Snake\", waits until the stream stops.",
            shows.detail(),
        )
        // Another dashboard is no program
        val clock = assertIs<BadgeShows.Streaming>(badgeShows(connected.copy(framesGoing = true, dashboard = "Time", dashboardProgram = null, report = BadgeReport.Unsupported)))
        assertEquals("The badge shows the \"Time\" dashboard as frames sent over Bluetooth, which can skip frames.", clock.detail())
        assertNull(clock.kept)
    }

    @Test
    fun switchingBetweenTheTwoFollowsWhatReallyHappens() {
        // Streaming a program
        val streaming = connected.copy(framesGoing = true, report = BadgeReport.Line(0, 0u), sent = null)
        assertIs<BadgeShows.Streaming>(badgeShows(streaming))
        // Run on badge: frames stop, the badge reports the program
        val sent = streaming.copy(framesGoing = false, report = BadgeReport.Line(3, ball.crc), sent = SentProgram(ball.id, "Ball", "aaaa0001"))
        assertIs<BadgeShows.Running>(badgeShows(sent))
        // Stream from app again: the program stays on the badge, behind the stream
        val again = assertIs<BadgeShows.Streaming>(badgeShows(sent.copy(framesGoing = true)))
        assertEquals("Ball", again.kept?.name)
        // The stream stops, by a pause or because the app can no longer send: after two seconds the badge is back at its program
        assertIs<BadgeShows.Running>(badgeShows(sent.copy(framesGoing = false)))
    }

    @Test
    fun anEarlierVersionOnTheBadgeIsToldApartFromTheOneInTheEditor() {
        // The program was sent, and edited afterwards: the library knows it under a new checksum
        val edited = ball.copy(crc = 0xAAAA0009u)
        val shows = assertIs<BadgeShows.Running>(badgeShows(connected.copy(library = listOf(edited, snake))))
        assertEquals(ProgramOnBadge(ball.id, "Ball", ball.crc), shows.program)
        assertEquals(Relation.OTHER_VERSION, relation(shows.kept, ball.id, edited.crc))
        assertEquals(Relation.THIS_VERSION, relation(shows.kept, ball.id, ball.crc))
        assertEquals(Relation.OTHER_PROGRAM, relation(shows.kept, snake.id, snake.crc))
        assertEquals(Relation.NOTHING, relation(null, ball.id, ball.crc))
        // Renamed since: the name of today
        val renamed = assertIs<BadgeShows.Running>(badgeShows(connected.copy(library = listOf(edited.copy(name = "Bouncer")))))
        assertEquals("Bouncer", renamed.program.name)
        // Deleted since: the name it was sent under
        assertEquals("Ball", assertIs<BadgeShows.Running>(badgeShows(connected.copy(library = emptyList()))).program.name)
    }

    @Test
    fun aProgramTheAppDidNotSendIsNotGivenAName() {
        // Sent from another device, so the record of what this app sent is stale
        val shows = assertIs<BadgeShows.Running>(badgeShows(connected.copy(report = BadgeReport.Line(3, 0x12345678u))))
        assertEquals(ProgramOnBadge(null, null, 0x12345678u), shows.program)
        assertEquals("The badge runs a program this app did not send itself, without this app. If someone switched animations with its button, the app cannot see that.", shows.detail())
        // A program of the library is recognised by its checksum, also when another device sent it
        assertEquals("Snake", assertIs<BadgeShows.Running>(badgeShows(connected.copy(report = BadgeReport.Line(3, snake.crc)))).program.name)
    }

    @Test
    fun aProgramThatFailedOnTheBadgeIsNotCalledRunning() {
        mapOf(2 to "has not played it", 4 to "rejected", 5 to "failed on the badge", 6 to "ran out of fuel").forEach { (stage, words) ->
            val shows = assertIs<BadgeShows.NotRunning>(badgeShows(connected.copy(report = BadgeReport.Line(stage, ball.crc))), "stage $stage")
            assertEquals("Not running on the badge", shows.title())
            assertTrue(shows.detail().startsWith("\"Ball\": ") && words in shows.detail(), shows.detail())
        }
        assertEquals(BadgeShows.NoProgram, badgeShows(connected.copy(report = BadgeReport.Line(0, 0u))))
        assertIs<BadgeShows.CannotTell>(badgeShows(connected.copy(report = BadgeReport.Line(7, ball.crc))))
    }

    @Test
    fun whatCannotBeKnownIsSaidAndNotGuessed() {
        // The last press was "Run on badge", but nothing the badge said backs it
        val old = assertIs<BadgeShows.CannotTell>(badgeShows(connected.copy(report = BadgeReport.Unsupported)))
        assertEquals("Connected, state unknown", old.title())
        assertEquals("This badge's firmware does not report on programs, so the app cannot tell what it shows. No frames are being sent.", old.detail())
        assertEquals("The badge did not answer when asked what it runs. No frames are being sent.", badgeShows(connected.copy(report = BadgeReport.Unanswered)).detail())
        assertIs<BadgeShows.CannotTell>(badgeShows(connected.copy(report = BadgeReport.NotRead)))
    }

    @Test
    fun everyStateHasItsOwnWords() {
        val states =
            listOf(
                BadgeShows.NoBadgeChosen,
                BadgeShows.NotConnected,
                badgeShows(connected),
                badgeShows(connected.copy(framesGoing = true)),
                badgeShows(connected.copy(report = BadgeReport.Line(5, ball.crc))),
                BadgeShows.NoProgram,
                badgeShows(connected.copy(report = BadgeReport.Unsupported)),
            )
        assertEquals(states.size, states.map { it.title() }.toSet().size)
    }
}
