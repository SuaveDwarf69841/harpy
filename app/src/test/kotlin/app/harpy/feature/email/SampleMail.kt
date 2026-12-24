package app.harpy.feature.email

/** Made-up email with the made-up clients in SampleData. Every address ends in example.com, which belongs to nobody. */
object SampleMail {
    const val OWN = "hello@example.com"
    private const val HOUR = 3_600_000L

    fun from(name: String, address: String, subject: String, id: String, answers: String = "", hoursAgo: Double = 1.0, seen: Boolean = false, bulk: Boolean = false, to: String = OWN, replyTo: String = "") = MailMessage(
        folder = MailFolder.INBOX, messageId = id, answers = answers, subject = subject, fromName = name, fromAddress = address, replyTo = replyTo,
        toAddresses = to, date = System.currentTimeMillis() - (hoursAgo * HOUR).toLong(), bulk = bulk, seen = seen,
    )

    fun mine(to: String, subject: String, id: String, answers: String = "", hoursAgo: Double = 1.0) = MailMessage(
        folder = MailFolder.SENT, messageId = id, answers = answers, subject = subject, fromAddress = OWN, toAddresses = to,
        date = System.currentTimeMillis() - (hoursAgo * HOUR).toLong(), mine = true, seen = true,
    )

    fun fill(provider: FakeProvider) = with(provider) {
        add(from("Priya Nair", "priya@example.com", "Harp for our wedding", "p1", hoursAgo = 98.0, seen = true), MailBody("Hi Willow,\n\nCould you play from 3 pm while guests arrive, and through the ceremony?\n\nPriya"))
        add(
            mine("priya@example.com", "Re: Harp for our wedding", "p2", "p1", 74.0),
            MailBody("Hi Priya,\n\nYes, I can do both. I'll bring the small amp for the lawn.\n\nWarm regards,\nWillow Harp"),
        )
        add(
            from("Priya Nair", "priya@example.com", "Re: Harp for our wedding", "p3", "p1 p2", 1.5),
            MailBody(
                "Wonderful, thank you! Two things:\n\n1. Could you play A Thousand Years while we sign?\n2. The run sheet is attached. Parking is at https://estate.example.com/parking.\n\nPriya\n\n" +
                    "On Tue, 22 Dec 2026 at 9:14 am, Willow Harp <hello@example.com> wrote:\n> Hi Priya,\n> Yes, I can do both.",
                attachments = listOf(FoundFile("1", "Run sheet.pdf", "application/pdf", 184_000), FoundFile("2", "Garden map.jpg", "image/jpeg", 2_310_000)),
            ),
        )
        add(from("Harbour View Events", "events@example.com", "New Year's Eve quote", "h1", hoursAgo = 27.0, seen = true), MailBody("The quote looks good. Can we move the start to 8 pm?"))
        add(from("Marcus Bell", "marcus@example.com", "Do you play funerals?", "m1", hoursAgo = 4.0), MailBody("Hello, my mother loved the harp. Would you be free next Friday morning, near Karrakatta?\n\nMarcus Bell\n0400 000 009"))
        add(
            from("Harp Strings Direct", "news@strings.example.com", "Summer string sale", "n1", hoursAgo = 30.0, bulk = true),
            MailBody("15% off gut strings until Sunday.", "<table><tr><td><h1>Summer string sale</h1><img src=\"https://strings.example.com/sale.png\"><p>15% off <b>gut strings</b> until Sunday.</p></td></tr></table>"),
        )
    }
}
