package com.vaultx.explorer.data

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareServiceTest {
    @Test fun `the notification can stop sharing, and the service ends with it`() {
        val service = Robolectric.buildService(ShareService::class.java).create()
        val notification = shadowOf(RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("Stop sharing", notification.actions.single().title)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }
}
