---
name: watching
description: The user waits for something to happen: a delivery, a booking or reservation, a changed or cancelled plan, or a coming event.
---

# Watching

Tell the user when it happens instead of checking again and again.

1. Look with schedule_list whether a watch for it exists already.
2. Create it with watch_create. In `about`, write what to tell and when it matters, complete in itself: a later run sees nothing else of this chat.
3. Use notification watches for messages from an app the user shares, with words that will really appear in them (shop, carrier, place, order name). Use once for a single delivery or confirmation. Use calendar watches to tell them minutes before an event.
4. Confirm in one line what you watch for and from which app.

If the app is not shared or access is off, say which switch in Settings, on your page turns it on. A set time is a schedule (schedule_create), not a watch. Remove a watch with schedule_remove when the thing has arrived or been called off.
