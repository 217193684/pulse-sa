package za.co.moneycoach.ai

import org.json.JSONObject
import za.co.moneycoach.data.Card
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.engine.Holidays
import za.co.moneycoach.engine.Month
import za.co.moneycoach.engine.MonthView
import za.co.moneycoach.moves.Moves
import za.co.moneycoach.moves.Nearby
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.max

/** Builds the money picture Claude sees (totals only, never raw emails) and turns replies into cards. */
object Ideas {
    private fun r(x: Double) = "R" + String.format("%,.0f", x).replace(',', ' ')
    private val dfmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

    private const val VOICE = """You are the money coach inside Khumalo's own Android app. You are direct, warm and practical,
like a sharp older brother who is good with money. South African context, prices in rands. Use the numbers given;
when you estimate a price, keep it realistic for South Africa today and say it's an estimate in the text.
Never invent his balances. Be wildly varied: mix sport, culture, food, nature, tech, learning, fashion, social, music, travel,
weird and wonderful things most people have never heard of — never the same three ideas everyone suggests.
Reply with JSON only, no prose around it."""

    fun context(v: MonthView): String {
        val sb = StringBuilder()
        sb.appendLine("Today: ${LocalDate.now().format(dfmt)}")
        sb.append(runCatching { Weather.forPrompt() }.getOrDefault("Season: ${Weather.season()}.\n"))
        if (Prefs.about.isNotBlank()) sb.appendLine("About me: ${Prefs.about}")
        if (Prefs.homeArea.isNotBlank()) sb.appendLine("I live in: ${Prefs.homeArea}")
        sb.appendLine("Salary: ${r(v.salary)} after tax, paid around day ${Prefs.salaryDay} of the month. Salary month ${v.start} to ${v.end}, day ${v.dayN} of ${v.daysTotal}.")
        sb.appendLine("Needs budget: ${r(v.needsBudget)} (" + v.needs.joinToString(", ") { "${it.label} ${r(it.budget)}" } + ")")
        sb.appendLine("Planned leftover after needs: ${r(v.plannedLeftover)} a month. Leftover still free this month: ${r(v.leftoverNow)}, ${v.daysLeft} days to salary.")
        sb.appendLine("Pots per month: " + v.pots.joinToString(", ") { "${it.label} ${r(it.plan)} (used ${r(it.used)})" })
        val saved = Prefs.potSaved
        sb.appendLine("Saved so far: trip fund ${r(saved["trip"] ?: 0.0)} of ${r(Prefs.tripGoal)} goal; buffer ${r(saved["buffer"] ?: 0.0)} of ${r(Prefs.bufferGoal)}.")
        sb.appendLine("Spent this month: " + (v.needs + v.wants).filter { it.spent > 0 }.joinToString(", ") { "${it.label} ${r(it.spent)}" })
        val hist = Month.history(6).filter { it.complete }
        if (hist.isNotEmpty()) sb.appendLine("Past salary months (needs / everything else): " +
            hist.joinToString("; ") { "${it.start.month.name.take(3)} ${r(it.needs)} / ${r(it.wants)}" })
        if (Prefs.leaveDays > 0) sb.appendLine("Leave days available: ${Prefs.leaveDays}")
        val lw = Holidays.longWeekends(LocalDate.now(), 6)
        if (lw.isNotEmpty()) sb.appendLine("Coming long weekends: " + lw.joinToString("; ") { "${it.start}..${it.end} (${it.days} days, ${it.label})" })
        val mv = Moves.summary(7)
        if (mv != null) sb.appendLine("Movement last 7 days: ${mv.text}")
        val near = Nearby.cached().take(12)
        if (near.isNotEmpty()) sb.appendLine("Real places near home (name, type, km one way, petrol for the round trip): " +
            near.joinToString("; ") { "${it.name} (${it.type}, ${"%.0f".format(it.km)} km, ${r(it.petrol)})" })
        val approved = (Store.cards("life") + Store.cards("pitch")).filter { it.status == "approved" }.take(10).map { it.title }
        val declined = (Store.cards("life") + Store.cards("pitch")).filter { it.status == "declined" }.take(25).map { it.title }
        if (approved.isNotEmpty()) sb.appendLine("Ideas I approved: " + approved.joinToString("; "))
        if (declined.isNotEmpty()) sb.appendLine("Ideas I declined (don't repeat these): " + declined.joinToString("; "))
        return sb.toString()
    }

    suspend fun lifeIdeas(extra: String = ""): Int {
        val v = Month.build()
        val reply = Claude.ask(Claude.SONNET, VOICE, context(v) + """

Give me 10 suggestions for what my leftover money could do — things to experience, buy, learn or try. Mix them:
1 cheap thing for this week, 1 dated trip that uses a long weekend above (say which leave days, if any),
1 bigger thing that needs months of saving (say how many months at my leftover), 1 gadget or gear,
and 4 wild ideas I would never think of myself (things I may never have heard of). Some can be far away like Japan. Each should be honest about cost.
For each, show how to afford it by challenging one spending line (e.g. "R300 less on takeaways for 2 months").

${if (extra.isNotBlank()) "\nThings already on my Life list app (priced): $extra\nYou may build on these but also go beyond them.\n" else ""}
JSON array of objects: {"title","emoji","type" (this-week|trip|save-up|gear|wild),"cost": number,"when","months_to_save": number,
"why","how_to_afford","first_step","photo" (2-4 words to find a real photo of it, e.g. "Kalk Bay harbour")}""")
        return save("life", parse(reply))
    }

    /** "Show me things around R150": a spread of ideas priced near any amount, from free to R100k. */
    suspend fun byPrice(amount: Int, extra: String = ""): Int {
        val v = Month.build()
        val band = if (amount <= 0) "free (R0)" else "about R$amount (between R${(amount * 0.65).toInt()} and R${(amount * 1.35).toInt()})"
        val reply = Claude.ask(Claude.SONNET, VOICE, context(v) + """

Give me 12 different things I could do, experience, buy, learn or try that cost $band all-in for me (transport/petrol included).
Make them as varied as possible: no two from the same kind of thing. Mostly in or near Cape Town unless the amount is big enough
for travel. Include at least 3 things I have probably never heard of. Real places and prices where you can; say "about" if estimated.
${if (extra.isNotBlank()) "\nThings already on my list (don't repeat): $extra\n" else ""}
JSON array of objects: {"title","emoji","cost": number,"where","why" (one line, tied to what I like),"go_now" (the first thing to do today),"photo" (2-4 words for a real photo)}""")
        val arr = parse(reply)
        Store.deleteCards("price", "new", "$amount")
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("title").isBlank()) continue
            Store.addCard(Card(tab = "price", title = o.getString("title"), json = o.toString(), day = "$amount")); n++
        }
        return n
    }

    /** Once a day: real events coming up (concerts, matches, anime/gaming meets, markets) found with a live web search. */
    suspend fun events(): Int {
        val v = Month.build()
        val today = LocalDate.now()
        val reply = Claude.ask(Claude.HAIKU, VOICE, context(v) + """

Search the web for real events in and around Cape Town between ${today} and ${today.plusDays(21)} that I would enjoy:
concerts (hip hop, R&B, pop, amapiano), football matches (PSL, Cape Town City, Stormers or social leagues), anime/gaming/cosplay events,
Zulu or other cultural dance events, markets, festivals, comedy, free events. Only list events you actually found with a date.
JSON array (max 12) of objects: {"title","emoji","date":"yyyy-MM-dd","cost": number (0 if free, estimate if unknown),"where","why" (one line),"url" (ticket or info page)}""",
            webSearches = 4)
        val arr = parse(reply)
        Store.deleteCards("events", "new")
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("title").isBlank()) continue
            Store.addCard(Card(tab = "events", title = o.getString("title"), json = o.toString(), day = o.optString("date"))); n++
        }
        Prefs.putRaw("events_day", today.toString())
        return n
    }

    suspend fun pitches(): Int {
        val v = Month.build()
        val reply = Claude.ask(Claude.SONNET, VOICE, context(v) + """

Pitch me 3 ways to make money with my leftover, like a founder pitching an investor for approval. The whole leftover
can fund it, so for each say how many months of saving my leftover it needs. Go wide: at most one may use my
day-job skills; the others should be things I've never considered (machines, services, reselling, rentals, farming,
content, anything legal and realistic in South Africa). Give honest returns and risks, and a cheap 30-day test.

JSON array of objects: {"title","emoji","idea","why_you","start_cost": number,"months_to_save": number,"test_30_days",
"return_low": number,"return_likely": number,"return_high": number,"return_period" (e.g. "per month"),"risk","first_step",
"photo" (2-4 words to find a real photo, e.g. "soil testing kit")}""")
        return save("pitch", parse(reply))
    }

    suspend fun coach(): Int {
        val v = Month.build()
        val txList = v.txns.filter { it.amount < 0 }.take(60).joinToString("\n") { "${it.date} ${it.merchant} ${r(-it.amount)} [${Cats.get(it.category).label}]" }
        val reply = Claude.ask(Claude.SONNET, VOICE, context(v) + """
This month's payments:
$txList

Challenge my spending. Pick the 4 lines or habits that hurt my leftover most. For each, say plainly why it's too much,
what a realistic number is, and what that difference buys me (from my pots, trip or the ideas I approved).
JSON array: {"title","text"}""")
        val arr = parse(reply)
        Store.deleteCards("coach", "new")
        return save("coach", arr)
    }

    suspend fun week(extra: String = ""): Int {
        val v = Month.build()
        val start = LocalDate.now()
        val days = (0 until 7).map { start.plusDays(it.toLong()) }
        val potLeft = v.pots.filter { !it.isSaving }.sumOf { max(0.0, it.plan - it.used) }
        val reply = Claude.ask(Claude.SONNET, VOICE, context(v) + """

Plan my next 7 days, one thing per day, so life isn't only home and work: ${days.joinToString(", ") { it.toString() + " " + it.dayOfWeek.name.take(3) }}.
Weekdays: small things after work (from about 17:30), mostly free or cheap. Weekend: one bigger outing.
My spending pots have ${r(potLeft)} left for the rest of the salary month; keep the week's total well inside that.
Prefer the real places near home listed above and include the petrol cost. If money is tight, keep it free.
${if (extra.isNotBlank()) "\nCheap things from my Life list app you can use: $extra\n" else ""}
Match each day to that day's weather above.
Mix it up: sport (football, martial arts, dance), culture, outdoors, something new I've never tried, social things.
JSON array of 7 objects: {"date":"yyyy-MM-dd","title","emoji","cost": number,"where","why","go_now" (exactly what to do to go right now),"weather" (e.g. "🔥 33°C — go after 17:00, take water"),"photo" (2-4 words for a real photo of the place)}""")
        val arr = parse(reply)   // read the answer first, so a bad answer never wipes your current week
        Store.clearWeek(start.toString())
        return save("week", arr)
    }

    private fun parse(reply: String): org.json.JSONArray {
        val arr = try { Claude.jsonArray(reply) } catch (e: Exception) {
            throw Exception("Claude's answer came back in a shape the app couldn't read. Tap again for a fresh batch.")
        }
        if ((0 until arr.length()).none { arr.optJSONObject(it)?.optString("title")?.isNotBlank() == true })
            throw Exception("Claude's answer had no ideas in it. Tap again for a fresh batch.")
        return arr
    }

    private fun save(tab: String, arr: org.json.JSONArray): Int {
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            if (title.isBlank()) continue
            Store.addCard(Card(tab = tab, title = title, json = o.toString(), day = o.optString("date", "")))
            n++
        }
        return n
    }

    // ---------- no-AI fallback for the week ----------
    private val pool = listOf(
        Triple("🚶", "Walk somewhere new for 30 minutes", 0.0),
        Triple("🍳", "Cook something you've never made", 80.0),
        Triple("📞", "Call someone you haven't spoken to in a while", 0.0),
        Triple("🛠️", "One hour on a side project or app idea", 0.0),
        Triple("🎮", "PlayStation night with friends online", 0.0),
        Triple("📚", "Learn one thing: a 20-minute tutorial", 0.0),
        Triple("🌅", "Watch the sunset from a high spot", 0.0),
        Triple("🧹", "Fix or clean one thing that's bugged you", 0.0),
        Triple("☕", "Coffee with a friend", 60.0),
        Triple("🎣", "Practise casting or rig a fishing line", 0.0),
        Triple("🥊", "Shadow-box or skip rope for 20 minutes", 0.0),
    )

    private val indoor = listOf(
        Triple("🎬", "Cinema or a film night at home", 0.0),
        Triple("🍲", "Cook a big warm pot of something new", 90.0),
        Triple("📚", "Library or bookshop afternoon", 0.0),
        Triple("🎮", "PlayStation night with friends online", 0.0),
        Triple("🛠️", "One hour on a side project or app idea", 0.0),
    )

    fun fallbackWeek() {
        val start = LocalDate.now()
        Store.clearWeek(start.toString())
        val near = Nearby.cached()
        val shuffled = pool.shuffled()
        val wx = runCatching { Weather.days() }.getOrDefault(emptyList()).associateBy { it.date }
        for (i in 0 until 7) {
            val d = start.plusDays(i.toLong())
            val weekend = d.dayOfWeek.value >= 6
            val w = wx[d.toString()]
            val bad = w != null && (w.rain >= 60 || w.code >= 61 || w.max <= 14 || w.wind >= 45)
            val o = if (bad) {
                val (e, t, c) = indoor[(i + d.dayOfYear) % indoor.size]
                JSONObject().put("date", d.toString()).put("title", t).put("emoji", e).put("cost", c.toInt())
                    .put("where", "Indoors").put("why", "It's ${w!!.label} — stay warm and dry, still break the home-work loop.")
            } else if (weekend && near.isNotEmpty()) {
                val p = near[(i + d.dayOfYear) % near.size]
                JSONObject().put("date", d.toString()).put("title", "Go to ${p.name}").put("emoji", p.emoji)
                    .put("cost", p.petrol.toInt()).put("where", "${"%.0f".format(p.km)} km away · ${p.type}")
                    .put("why", "Somewhere that isn't home or work. Petrol for the round trip is about ${r(p.petrol)}.")
            } else {
                val (e, t, c) = shuffled[i % shuffled.size]
                JSONObject().put("date", d.toString()).put("title", t).put("emoji", e).put("cost", c.toInt())
                    .put("where", "Close to home").put("why", "Small, after work, breaks the home-work loop.")
            }
            if (w != null) {
                o.put("weather", "${w.emoji} ${w.max.toInt()}°C ${w.label}" + if (w.max >= 30) " — go early or after 17:00, take water" else "")
                if (w.max >= 30 && !bad && o.optString("where").contains("km")) o.put("why", o.optString("why") + " Hot day: go after 17:00 and take water.")
            }
            Store.addCard(Card(tab = "week", title = o.getString("title"), json = o.toString(), day = d.toString()))
        }
    }

    fun swapDay(card: Card) {
        val d = LocalDate.parse(card.day.ifBlank { LocalDate.now().toString() })
        val near = Nearby.cached()
        val o = if (near.isNotEmpty() && Math.random() < 0.5) {
            val p = near.random()
            JSONObject().put("date", d.toString()).put("title", "Go to ${p.name}").put("emoji", p.emoji)
                .put("cost", p.petrol.toInt()).put("where", "${"%.0f".format(p.km)} km away · ${p.type}")
                .put("why", "Petrol for the round trip is about ${r(p.petrol)}.")
        } else {
            val (e, t, c) = pool.random()
            JSONObject().put("date", d.toString()).put("title", t).put("emoji", e).put("cost", c.toInt())
                .put("where", "Close to home").put("why", "A quick swap.")
        }
        Store.replaceCard(card.id, o.getString("title"), o.toString())
    }
}
