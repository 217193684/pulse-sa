# Money Coach

A personal Android app that watches money from salary day to salary day, challenges spending, and turns the leftover into trips, experiences and money-making pitches.

* Reads Standard Bank MyUpdates alert emails from Gmail (IMAP + app password, only emails from Standard Bank), instantly when Gmail shows the notification, otherwise every 15 minutes.
* **Money** — salary-month view, needs vs wants, pots, live challenges, balance run-down chart, "possibly missing" transactions from balance gaps.
* **Life** — trip fund and buffer with dates, long weekends (SA public holidays + leave bridges), AI ideas to approve or decline, link to Go Somewhere.
* **Pitches** — AI business pitches funded by the leftover, each with months of saving needed.
* **Week** — a rolling 7-day plan, a home-and-work-loop nudge from on-phone location points, and real nearby places (OpenStreetMap) with petrol cost.
* Claude API calls are priced from returned token counts and stop at a monthly cap.

No personal figures live in this repo: salary, budgets and rules are pasted into the app on the phone.

Every push to the `moneycoach` branch builds an APK and publishes it to the `moneycoach-latest` release:
https://github.com/217193684/pulse-sa/releases/download/moneycoach-latest/MoneyCoach.apk
