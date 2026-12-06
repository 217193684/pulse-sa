package za.co.weekquest.engine

data class Achievement(
    val code: String,
    val group: String,
    val title: String,
    val description: String,
    val emoji: String,
    val xp: Int,
    val secret: Boolean = false,
    /** progress as (current, target); unlocked when current >= target */
    val progress: (Stats) -> Pair<Int, Int>,
) {
    fun isMet(s: Stats): Boolean = progress(s).let { it.first >= it.second }
}

object Achievements {
    private fun a(code: String, group: String, title: String, desc: String, emoji: String, xp: Int,
                  secret: Boolean = false, p: (Stats) -> Pair<Int, Int>) =
        Achievement(code, group, title, desc, emoji, xp, secret, p)

    val all: List<Achievement> = listOf(
        // Getting started
        a("first_step", "Getting Started", "First Step", "Complete your first task.", "👣", 25) { it.completedCount to 1 },
        a("planner", "Getting Started", "The Planner", "Plan your first week.", "🗓️", 25) { it.weeksPlanned.size to 1 },
        a("first_week", "Getting Started", "First Week", "Complete every goal in a weekly plan.", "🏁", 100) { it.fullWeeks.size to 1 },
        a("level_5", "Getting Started", "Getting Somewhere", "Reach Level 5.", "🚀", 100) { it.level.level to 5 },
        a("first_photo", "Getting Started", "Say Cheese", "Document an activity with a photograph.", "📸", 25) { it.photosCount to 1 },

        // Explorer
        a("outdoor_5", "Explorer", "Fresh Air", "Complete five adventures or outdoor activities.", "🌄", 100) { it.cat("adventure") to 5 },
        a("places_3", "Explorer", "New Horizons", "Complete activities in three different places.", "🗺️", 100) { it.distinctLocations to 3 },
        a("adventures_10", "Explorer", "Seasoned Adventurer", "Complete ten adventures.", "🧭", 250) { it.cat("adventure") to 10 },
        a("places_10", "Explorer", "Cartographer", "Complete activities in ten different places.", "📍", 250) { it.distinctLocations to 10 },

        // Master chef
        a("cook_5", "Master Chef", "Home Cook", "Complete five cooking goals.", "🍲", 100) { it.cat("cooking") to 5 },
        a("first_bake", "Master Chef", "First Bake", "Bake your first cake or bread.", "🍞", 50) {
            it.titleCount(null, "bake", "bread", "cake", "muffin", "cookie", "biscuit", "pie") to 1
        },
        a("recipes_10", "Master Chef", "Recipe Collector", "Try ten new recipes.", "👨‍🍳", 250) { it.cat("cooking") to 10 },

        // Builder
        a("lego_first", "Builder", "Brick by Brick", "Complete your first LEGO set.", "🧱", 75) { it.titleCount(null, "lego") to 1 },
        a("build_3", "Builder", "Builder", "Complete three building projects.", "🛠️", 150) { it.cat("building") to 3 },

        // Mind & body
        a("learn_5", "Mind & Body", "Curious Mind", "Complete five learning goals.", "🧠", 100) { it.cat("learning") to 5 },
        a("fit_5", "Mind & Body", "Moving Forward", "Complete five health or fitness goals.", "🏃", 100) { it.cat("health") to 5 },
        a("social_3", "Mind & Body", "Good Company", "Complete three social experiences.", "🎉", 75) { it.cat("social") to 3 },
        a("hobby_5", "Mind & Body", "Hobbyist", "Complete five hobby goals.", "🎣", 100) { it.cat("hobbies") to 5 },

        // Consistency
        a("streak_4", "Consistency", "On a Roll", "Complete goals four weeks in a row.", "🔥", 200) { it.longestStreak to 4 },
        a("streak_12", "Consistency", "Unstoppable", "Complete goals twelve weeks in a row.", "☄️", 500) { it.longestStreak to 12 },
        a("goals_25", "Consistency", "Quarter Century", "Complete 25 goals.", "🥉", 150) { it.completedCount to 25 },
        a("goals_100", "Consistency", "Centurion", "Complete 100 goals.", "🥈", 500) { it.completedCount to 100 },
        a("goals_250", "Consistency", "Life Collector", "Complete 250 goals.", "🥇", 1000) { it.completedCount to 250 },
        a("full_weeks_10", "Consistency", "Clean Sweep", "Complete every goal in ten weekly plans.", "🧹", 400) { it.fullWeeks.size to 10 },
        a("level_10", "Consistency", "Adventurer", "Reach Level 10.", "⛰️", 200) { it.level.level to 10 },
        a("level_20", "Consistency", "Experienced", "Reach Level 20.", "🏔️", 400) { it.level.level to 20 },
        a("level_50", "Consistency", "Master Explorer", "Reach Level 50.", "🌋", 1000) { it.level.level to 50 },
        a("level_100", "Consistency", "Legendary", "Reach Level 100.", "👑", 2500) { it.level.level to 100 },
        a("photos_25", "Consistency", "Scrapbooker", "Capture 25 photographs.", "🖼️", 100) { it.photosCount to 25 },

        // Secret
        a("midnight", "Secret", "The Midnight Achiever", "Completed a task late at night.", "🌙", 75, true) { it.lateNight to 1 },
        a("early_bird", "Secret", "The Early Bird", "Completed a task before 7 in the morning.", "🐦", 75, true) { it.earlyBird to 1 },
        a("new_place", "Secret", "The Adventurer", "Completed an activity somewhere with a named location.", "🏕️", 50, true) { it.distinctLocations to 1 },
        a("unexpected_chef", "Secret", "The Unexpected Chef", "Completed three cooking activities.", "🧑‍🍳", 75, true) { it.cat("cooking") to 3 },
        a("collector", "Secret", "The Collector", "Documented 50 activities with photographs.", "🗃️", 300, true) { it.activitiesWithPhotos to 50 },
        a("completionist", "Secret", "The Completionist", "Finished a weekly plan of five or more goals.", "💯", 200, true) { it.biggestFullWeek to 5 },
        a("renaissance", "Secret", "Renaissance Soul", "Completed goals in six different categories.", "🎨", 200, true) { it.distinctCategories to 6 },
        a("comeback", "Secret", "The Comeback", "Completed a goal you had postponed twice.", "🔄", 100, true) { it.comebacks to 1 },
        a("slow_burn", "Secret", "Slow Burn", "Completed a task two weeks or more after starting it.", "🕯️", 75, true) { it.slowBurns to 1 },
        a("speed_run", "Secret", "Speed Run", "Started and completed a task within 30 minutes.", "⚡", 50, true) { it.speedRuns to 1 },
        a("hat_trick", "Secret", "Hat Trick", "Completed three goals in a single day.", "🎩", 100, true) { it.maxPerDay to 3 },
        a("five_stars", "Secret", "Pure Joy", "Rated ten experiences five stars.", "🌟", 150, true) { it.fiveStars to 10 },
        a("storyteller", "Secret", "The Storyteller", "Wrote ten long reflections.", "✍️", 150, true) { it.longReflections to 10 },
        a("dear_diary", "Secret", "Dear Diary", "Wrote five journal entries.", "📔", 75, true) { it.journalCount to 5 },
        a("sunday_ritual", "Secret", "Sunday Ritual", "Planned four weeks on a Sunday.", "☀️", 150, true) { it.sundayPlannedWeeks to 4 },
        a("weekend_warrior", "Secret", "Weekend Warrior", "Completed five goals on weekends.", "🛡️", 100, true) { it.weekend to 5 },
        a("first_timer", "Secret", "First Timer", "Completed five things that were completely new to you.", "🌱", 150, true) { it.newExperiences to 5 },
        a("mystery", "Secret", "Mystery Solved", "Completed a Mystery Challenge.", "🎲", 100, true) { it.mysteryCompleted to 1 },
        a("bonus_hunter", "Secret", "Bonus Hunter", "Completed five bonus goals.", "🎁", 100, true) { it.bonusCompleted to 5 },
        a("one_year", "Secret", "One Year Lived", "Kept your quest going for a whole year.", "🎂", 500, true) {
            (if (it.daysSinceFirst >= 365 && it.completedCount > 0) 1 else 0) to 1
        },
    )

    val byCode = all.associateBy { it.code }
    val groups: List<String> = all.map { it.group }.distinct()
}
