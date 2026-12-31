package app.harpy.feature.clients

import app.harpy.data.ClientContact
import app.harpy.data.HarpyData

/** Priya with a number at work, a groom and a planner, and Harbour View with a second email. */
fun HarpyData.withContacts() = copy(
    clientContacts = listOf(
        ClientContact(1, 1, "Sam Lee", "Groom", "0400 000 010", "sam@example.com", 0),
        ClientContact(2, 1, role = "Work", phone = "08 5550 0001", position = 1),
        ClientContact(3, 1, "Jo Marsh", "Planner", email = "jo@example.com", position = 2),
        ClientContact(4, 3, role = "Functions", email = "functions@example.com"),
    ),
)
