package app.portfolioengine.model

/** The game has no reference to balances, risk preferences, orders or the engine. */
enum class Sector(val title: String, val badge: String) {
    SIGNAL("First light", "Signal finder"),
    COURSE("Flight plan", "Course keeper"),
    VAULT("Cargo bay", "Vault keeper"),
    SUIT("Pilot gear", "Shield bearer"),
    TIME("Time Machine", "Time traveller"),
    CHART("Observatory", "Stargazer"),
}

enum class Quest(
    val sector: Sector, val title: String, val question: String, val answer: String,
    val alternative: String, val explanation: String,
    val dial: Int? = null, val unit: String = "%",
) {
    PRICES(Sector.SIGNAL, "Stale signal", "The last check is dated Friday. It’s Monday morning. What does your chart actually show?",
        "Friday’s snapshot", "Live Monday prices", "The date above your portfolio tells you which close the engine used."),
    IMPORT(Sector.SIGNAL, "Double vision", "Two statements show the same 10 units in the same account. How many units do you own?",
        "10 units", "20 units", "Two exports can describe one holding. Check the account and date in the preview."),
    LOT(Sector.SIGNAL, "Cargo manifest", "You bought 10 units at ₹40 each. Which amount is the total purchase cost before fees?",
        "₹400", "₹40", "Quantity times price gives the total. A per-unit price and a total belong in different fields."),
    BACKUP(Sector.SIGNAL, "Escape pod", "Which item travels inside a portfolio backup?",
        "My saved profile and holdings", "Only a picture of the chart", "The backup can contain personal figures. Store it somewhere private."),

    DRIFT(Sector.COURSE, "Correct the orbit", "A fictional portfolio is at 65% equity. Its target is 50%. Set the gap in percentage points.",
        "15 points", "", "65 minus 50 is a gap of 15 percentage points. A gap alone doesn’t tell you whether to trade.", 15, " pts"),
    COST(Sector.COURSE, "Fuel budget", "A model estimates a ₹600 benefit before ₹400 in fees and ₹300 in tax. What remains?",
        "−₹100", "+₹200", "₹600 − ₹400 − ₹300 = −₹100. The Plan shows costs alongside the proposed moves."),
    HOLD(Sector.COURSE, "Cruise control", "The plan says Hold. What has happened at your broker?",
        "Nothing", "Orders were placed", "Portfolio Engine compares choices. It has no order placement function."),
    CRASH(Sector.COURSE, "Storm drill", "You open an exit drill. What changes in your portfolio?",
        "Nothing, it’s a simulation", "The app moves funds to cash", "The drill estimates the impact of an exit. The warning is a model signal."),

    WEIGHT(Sector.VAULT, "Balance the cargo", "A ₹1,000 cargo contains ₹350 of gold. Set gold’s weight.",
        "35%", "", "The gold slice is 350 ÷ 1,000, or 35%.", 35),
    CASH(Sector.VAULT, "Reserve tank", "A ₹60,000 reserve covers expenses of ₹15,000 a month. Set the number of complete months.",
        "4 months", "", "₹60,000 ÷ ₹15,000 covers four full months.", 4, " mo"),
    DEPOSIT(Sector.VAULT, "Time lock", "Where would you look to see the cost of leaving a fixed deposit early?",
        "The break-early estimate", "The maturity date alone", "The deposit view separates the maturity value from the early withdrawal estimate."),
    OTHER(Sector.VAULT, "Hidden cargo", "You add property to Other assets. Can the planner put it on a sell order?",
        "No", "Yes", "Other assets help describe your total mix. They sit outside the trading plan."),

    RISK(Sector.SUIT, "Set your course", "What does the investment horizon in Profile measure?",
        "Years until I need the money", "Years since I opened the account", "The horizon describes your time available from today."),
    ARMOUR(Sector.SUIT, "Shield check", "Your policy lists ₹5 lakh cover and a ₹12,000 annual premium. Which belongs in Health cover?",
        "₹5 lakh", "₹12,000", "Cover is the policy amount. The premium is the price of the policy. Armour records what you enter."),
    INCOME(Sector.SUIT, "Split the payload", "A salary total already includes an RSU perquisite. You’ve entered it in the RSU field. What goes in gross salary?",
        "The salary excluding that RSU amount", "The total including the same RSUs", "Profile adds these fields together. Split them once to avoid counting income twice."),
    STOCK(Sector.SUIT, "Shared gravity", "Your employer pays your salary and grants you its shares. What do they have in common?",
        "Exposure to one company", "Independent sources of risk", "The same company can affect both income and share value. The profile check highlights that overlap."),

    DECADE(Sector.TIME, "Pick the timeline", "Where does the 10-year Time Machine start?",
        "A model ₹10 lakh in Nifty", "My present holdings", "The decade comparison gives every strategy the same start. The 12-month replay uses your holdings."),
    REPLAY(Sector.TIME, "Echo location", "A simulated order is proposed on Monday and filled on Tuesday. When does ownership change in the simulation?",
        "Tuesday", "Monday", "The replay distinguishes a decision from its later execution."),
    WINDOW(Sector.TIME, "Window jump", "A strategy led in six of eight windows. Set its historical win rate.",
        "75%", "", "6 ÷ 8 = 75%. The windows overlap, so this isn’t a probability of future success.", 75),
    FALL(Sector.TIME, "Gravity well", "A simulated chart peaks at ₹1,000, then dips to ₹800. Set the size of the fall from the peak.",
        "20%", "", "The fall is ₹200 from a peak of ₹1,000. The largest such fall is the maximum drawdown.", 20),

    SCENARIO(Sector.CHART, "Parallel worlds", "You switch from Base to Bear in the asset report. What changed?",
        "The scenario assumptions", "My saved investments", "Scenarios let you compare possible outcomes while your holdings stay the same."),
    GOLD(Sector.CHART, "Gold signal", "Two city quotes show different gold prices. What must match for a comparison?",
        "Purity, weight and date", "Only the city name", "The metal report separates rates by purity. Use the same units and date."),
    SILVER(Sector.CHART, "Silver signal", "A silver quote is ₹90,000 per kilogram. What’s the equivalent for 10 grams?",
        "₹900", "₹9,000", "There are one hundred 10 g portions in 1 kg. Divide the quoted price by 100."),
    CHARTS(Sector.CHART, "Read the stars", "Two replay lines start at 100. One ends at 110. What was its change?",
        "A 10% rise", "A ₹110 gain", "A normalised chart shows change from the starting level, independent of the starting rupee amount."),
}

// Persist the stable names, never the ordinal or a separately incremented XP counter.
data class FlightLog(val stars: Set<Quest> = emptySet()) {
    val xp get() = stars.size * 25
    val level get() = 1 + stars.size / 4
    val rank get() = ranks[level - 1]
    fun earned(sector: Sector) = Quest.entries.all { it.sector != sector || it in stars }
    fun next(sector: Sector? = null) = Quest.entries.firstOrNull { it !in stars && (sector == null || it.sector == sector) }
    fun solve(q: Quest) = copy(stars = stars + q)

    companion object {
        val ranks = listOf("Cadet", "Scout", "Pathfinder", "Navigator", "Commander", "Captain", "Starfarer")
        fun read(keys: Set<String>) = FlightLog(Quest.entries.filter { it.name in keys }.toSet())
    }
}
