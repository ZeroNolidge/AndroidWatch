package com.androidwatch.launcher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationFeedTest {
    @After fun reset() {
        NotificationFeed.items.value = emptyList()
        NotificationFeed.phoneItems.value = emptyList()
    }

    @Test fun mergesNewestFirstAndSkipsPhoneLinkDuplicates() {
        NotificationFeed.phoneItems.value = listOf(
            FeedItem("phone|a", "Messages", "Alex", "Lunch?", time = 300, open = null, fromPhone = true),
        )
        NotificationFeed.items.value = listOf(
            // Phone Link's own copy of the same phone notification, seen by the watch listener: skip it.
            FeedItem("0|com.androidwatch.phonelink|123|null|10123", "Phone Link", "Alex", "Lunch?", time = 301, open = null),
            // A genuine watch notification.
            FeedItem("0|com.android.vending|7|null|10050", "Play Store", "Updated", "", time = 200, open = null),
        )
        val all = NotificationFeed.all()
        assertEquals(listOf("phone|a", "0|com.android.vending|7|null|10050"), all.map { it.key })
    }

    @Test fun phoneOnlyWorksWithoutWatchAccess() {
        NotificationFeed.phoneItems.value = listOf(
            FeedItem("phone|b", "WhatsApp", "Mum", "Call grandma", time = 100, open = null, fromPhone = true),
        )
        assertEquals("Mum: Call grandma", NotificationFeed.all().first().line)
    }
}
