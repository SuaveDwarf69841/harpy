package app.harpy.feature.contracts

import app.harpy.data.ContractKind

const val NOT_LEGAL_ADVICE = "This wording is a starting point, not legal advice. Change it to suit how you work, and have a lawyer check it before you rely on it."

/*
 * Written in plain English to be fair to both sides. Under the Australian Consumer Law an unfair
 * term in a standard contract is void, so these don't let the harpist keep more than a cancelled
 * booking really cost. Sources, read in December 2026:
 * https://www.consumer.vic.gov.au/consumers-and-businesses/products-and-services/business-practices/contracts/guidance-for-tourism-businesses
 * https://www.accc.gov.au/business/selling-products-and-services/small-business-toolkit/unfair-contract-terms/types-of-terms-that-may-be-unfair
 */

fun startingWording(kind: ContractKind): List<Clause> = when (kind) {
    ContractKind.PERFORMANCE -> PERFORMANCE
    ContractKind.LESSONS -> LESSONS
}

private val YOUR_RIGHTS = Clause("Your rights", "Nothing in this agreement takes away rights you have under the Australian Consumer Law.")

private val PERFORMANCE = listOf(
    Clause(
        "The booking",
        "[your business] (“the harpist”) will play for [client] (“you”).\nEvent: [event]\nDate: [date]\nPlaying: [start time] to [finish time]\nPlace: [venue]",
    ),
    Clause("Fee and payment", "[fee and payment]"),
    Clause(
        "Setting up",
        "The harpist will arrive at about [arrival time] to set up and tune. Please make sure someone can let them in, and tell them beforehand about stairs, gravel, sand or a long walk from the car park.",
    ),
    Clause(
        "Looking after the harp",
        "The harp needs a firm, level space about two metres square, out of direct sun, rain, strong wind and extreme heat. For an outdoor event, please arrange shade or cover and somewhere dry to move to. The harpist may move, pause or stop if the harp or anyone near it could be harmed. If that happens, they will do their best to carry on somewhere safe.",
    ),
    Clause(
        "Music",
        "Please send song requests at least four weeks before the event. The harpist will play them where they suit the harp and there is time to prepare, and will choose the rest of the music to fit the occasion.",
    ),
    Clause("If the event runs late", "The harpist will stay longer if they can. Extra time is charged at a rate you both agree to on the day, before it starts."),
    Clause("Changing the date", "Tell the harpist as soon as you can. If they are free on the new date, everything you have paid moves to it."),
    Clause(
        "If you cancel",
        "Please cancel in writing. The harpist will refund what you have paid, less a reasonable amount for costs already spent and for work turned away to keep your date free. If they fill the date with another booking, they will take that into account.",
    ),
    Clause(
        "If the harpist can't play",
        "If illness, an accident or something else outside their control stops the harpist playing, they will tell you straight away and try to find a replacement you are happy with. If they can't, they will refund everything you have paid for the music you didn't receive.",
    ),
    Clause(
        "If the event can't go ahead",
        "If something outside everyone's control stops the event, such as a flood, a fire or a government order, you and the harpist will first try to agree on a new date. If that isn't possible, the harpist will refund what you have paid, less reasonable costs already spent.",
    ),
    Clause("Photos and recording", "You and your guests are welcome to take photos and short videos. Please ask the harpist before streaming or publishing a whole performance."),
    YOUR_RIGHTS,
)

private val LESSONS = listOf(
    Clause(
        "The lessons",
        "[your business] (“the teacher”) will teach harp to the student named by [client] (“you”).\nStudent: $BLANK\nFirst lesson: [date], [start time] to [finish time]\nPlace: [venue]",
    ),
    Clause("Fees", "[fee and payment]"),
    Clause(
        "Missing a lesson",
        "Please give at least 24 hours' notice if the student can't come, and the teacher will offer another time. With less notice the lesson may still be charged, unless the teacher fills the time. Nobody should come to a lesson while they are sick, so please ring as early as you can.",
    ),
    Clause("If the teacher can't teach", "The teacher will tell you as early as they can and offer another time. If none suits you, you won't be charged for that lesson, or it will be refunded."),
    Clause("Harp and music", "The student needs a harp to practise on at home. The teacher can advise on hiring or buying one. Sheet music and strings are not included in the fee."),
    Clause("Students under 18", "A parent or guardian signs this agreement, is welcome to sit in on any lesson, and makes sure the student is collected on time."),
    Clause("Photos and recording", "Neither the teacher nor the family will share photos or recordings of the student without the other's permission."),
    Clause("Stopping lessons", "Either side can stop lessons with two weeks' notice. Any lessons already paid for and not given after that time will be refunded."),
    YOUR_RIGHTS,
)
