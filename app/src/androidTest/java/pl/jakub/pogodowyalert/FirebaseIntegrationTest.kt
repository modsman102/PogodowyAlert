package pl.jakub.pogodowyalert

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Uses a temporary account and removes it after exercising the real Firebase SDK. */
@RunWith(AndroidJUnit4::class)
class FirebaseIntegrationTest {
    @Test fun registerSignOutSignInAndRejectWrongPassword() = runBlocking {
        val auth = FirebaseAuth.getInstance()
        assertNull("Run this check while the app is signed out", auth.currentUser)
        val email = "integration-${UUID.randomUUID()}@example.com"
        val password = "Test-${UUID.randomUUID()}!"
        var created = false
        try {
            val registered = auth.createUserWithEmailAndPassword(email, password).await()
            created = true
            val uid = registered.user!!.uid
            assertEquals(email, auth.currentUser!!.email)
            auth.signOut()
            assertNull(auth.currentUser)
            try {
                auth.signInWithEmailAndPassword(email, "wrong-password").await()
                fail("Wrong credentials must be rejected")
            } catch(expected: com.google.firebase.auth.FirebaseAuthInvalidCredentialsException) { }
            val signedIn = auth.signInWithEmailAndPassword(email, password).await()
            assertEquals(uid, signedIn.user!!.uid)
        } finally {
            if (created) {
                if (auth.currentUser?.email != email) auth.signInWithEmailAndPassword(email, password).await()
                auth.currentUser!!.delete().await()
            }
            auth.signOut()
        }
    }
}
