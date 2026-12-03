package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app_name matches KyroStore in English and متجر كايرو in Arabic`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val enConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale.ENGLISH)
        }
        val enContext = context.createConfigurationContext(enConfig)
        assertEquals("KyroStore", enContext.getString(R.string.app_name))

        val arConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale("ar"))
        }
        val arContext = context.createConfigurationContext(arConfig)
        assertEquals("متجر كايرو", arContext.getString(R.string.app_name))
    }

    @Test
    fun `firestore REST commit JSON builds valid create payload with precondition`() {
        val jsonStr = com.example.data.repository.PublisherRepository.buildFirestoreCreateCommitJson(
            projectId = "proj-1",
            databaseId = "db-1",
            documentPath = "apk_manifests/a_abc/chunks/0",
            fields = mapOf(
                "ownerId" to org.json.JSONObject().put("stringValue", "uid123"),
                "index" to org.json.JSONObject().put("integerValue", "0")
            ),
            serverTimestampField = "createdAt"
        )
        val root = org.json.JSONObject(jsonStr)
        val write = root.getJSONArray("writes").getJSONObject(0)
        assertEquals(false, write.getJSONObject("currentDocument").getBoolean("exists"))
        assertEquals(
            "projects/proj-1/databases/db-1/documents/apk_manifests/a_abc/chunks/0",
            write.getJSONObject("update").getString("name")
        )
        val transform = write.getJSONArray("updateTransforms").getJSONObject(0)
        assertEquals("createdAt", transform.getString("fieldPath"))
        assertEquals("REQUEST_TIME", transform.getString("setToServerValue"))
    }
}
