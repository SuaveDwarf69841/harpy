package app.harpy.feature.gigs

import app.harpy.data.*

/** A Folk in the Yard under way (1), one that is over (2), and an album launch that has only just been thought of (3). Everyone in them is made up. */
fun HarpyData.withGigs(today: Long): HarpyData {
    val done = mapOf("Book the musicians" to "", "Design the graphics" to "", "Send out the promo" to "", "Book the sound guy" to "Kit Marlow", "Make the demos" to "")
    val under = usualTasks(GigKind.FOLK_IN_THE_YARD).mapIndexed { i, task ->
        val state = when {
            task.title == "Format graphics for posters" -> GigTaskState.NOT_NEEDED
            task.title in done || task.daysBefore >= 84 || task.title.startsWith("Format") -> GigTaskState.DONE
            else -> GigTaskState.TO_DO
        }
        task.copy(id = i + 1L, gigId = 1, state = state, who = done[task.title].orEmpty(), atMinute = if (task.title == "Time of prayer") 17 * 60 + 20 else null)
    }
    val over = usualTasks(GigKind.FOLK_IN_THE_YARD).mapIndexed { i, task -> task.copy(id = 101L + i, gigId = 2, state = GigTaskState.DONE) }
    val launch = fitted(usualTasks(GigKind.OTHER), 50).mapIndexed { i, task -> task.copy(id = 201L + i, gigId = 3) }
    fun yard(id: Long, day: Long) = Booking(id, "", BookingType.EVENT, date = day, startMinute = 18 * 60 + 30, endMinute = 21 * 60, venue = "The Yard", address = "3 Example Lane, Fremantle WA", noCharge = true)
    return copy(
        bookings = (bookings + yard(40, today + 29).copy(title = "Folk in the Yard, summer") + yard(41, today - 120).copy(title = "Folk in the Yard", status = BookingStatus.COMPLETED) +
            Booking(42, "Album launch", BookingType.EVENT, date = today + 50, startMinute = 19 * 60, endMinute = 22 * 60, noCharge = true)).sortedBy { it.date },
        gigs = listOf(
            Gig(1, 40, doorsMinute = 18 * 60, tickets = 80, humanitixLink = "https://events.humanitix.com/example", facebookLink = "https://www.facebook.com/events/1", instagramLink = "https://www.instagram.com/p/example/"),
            Gig(2, 41, doorsMinute = 18 * 60, tickets = 60),
            Gig(3, 42, GigKind.OTHER, "Album launch"),
        ),
        gigTasks = (under + over + launch).sortedBy { it.position },
        musicians = listOf(
            Musician(1, "Asha Verma", "Fiddle and vocals", "0400 000 011", "asha@example.com", "Can't start before 5 pm on a Friday"),
            Musician(2, "Ben Okoro", "Cajon and shakers", "0400 000 012", "ben@example.com"),
            Musician(3, "Noor Haddad", "Oud", "", "noor@example.com"),
            Musician(4, "Wren Doyle"),
        ),
        musicianGear = listOf(
            MusicianGear(1, 1, "Vocal microphone", 1), MusicianGear(2, 1, "Clip-on microphone", 1, brings = true, position = 1),
            MusicianGear(3, 2, "Instrument microphone", 2), MusicianGear(4, 2, "Stool", 1, brings = true, position = 1),
            MusicianGear(5, 3, "DI box", 1), MusicianGear(6, 3, "Oud stand", 1, brings = true, position = 1),
        ),
        gigMusicians = listOf(GigMusician(1, 1, booked = true, demosSentOn = today - 3), GigMusician(1, 2, booked = true), GigMusician(1, 3), GigMusician(2, 1, booked = true)),
        gigGear = listOf(
            GigGear(1, 1, "PA speaker", 2, "Kit, the sound guy", ready = true), GigGear(2, 1, "Mixing desk", 1, "Kit, the sound guy", position = 1),
            GigGear(3, 1, "Vocal microphone", 1, "Mine", position = 2), GigGear(4, 1, "Fairy lights", 3, position = 3),
        ),
        setListItems = setListItems + SetListItem(40, 40, 3, "She Moved Through the Fair", "Opener", false, 0) + SetListItem(41, 40, 4, "A Thousand Years", "", false, 1),
        demos = listOf(
            Demo(1, 3, "She Moved Through the Fair", "demo-1.mp3", "", "In D, slower than the recording everyone knows"),
            Demo(2, null, "Yard Song", null, "https://soundcloud.com/example/yard-song"),
        ),
        gigCounts = listOf(
            GigCount(1, CountSource.HUMANITIX, today - 9, sold = 4, takenCents = 10_000), GigCount(1, CountSource.HUMANITIX, today - 5, sold = 11, takenCents = 27_500),
            GigCount(1, CountSource.HUMANITIX, today - 2, sold = 26, takenCents = 65_000), GigCount(1, CountSource.HUMANITIX, today, sold = 31, takenCents = 77_500),
            GigCount(1, CountSource.FACEBOOK, today - 5, going = 12, interested = 48, reach = 910), GigCount(1, CountSource.FACEBOOK, today - 1, going = 19, interested = 73, reach = 1_640),
            GigCount(1, CountSource.INSTAGRAM, today - 1, likes = 86, comments = 9, shares = 14, reach = 1_205),
            GigCount(2, CountSource.HUMANITIX, today - 120, sold = 60, takenCents = 150_000, checkedIn = 57),
        ).sortedBy { it.day },
    )
}
