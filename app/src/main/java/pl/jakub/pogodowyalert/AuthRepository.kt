package pl.jakub.pogodowyalert

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.*
import kotlinx.coroutines.tasks.await

data class Account(val uid: String, val email: String)
data class AuthState(val configured: Boolean = false, val account: Account? = null,
    val busy: Boolean = false, val message: String? = null, val error: String? = null)
enum class AuthAction { SIGN_IN, REGISTER, RESET_PASSWORD }

class AuthRepository(context: Context) {
    private val app = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context)
    private val auth = app?.let(FirebaseAuth::getInstance)
    val configured get() = auth != null
    fun observe(onChange: (Account?) -> Unit): () -> Unit {
        val listener = FirebaseAuth.AuthStateListener { firebase ->
            onChange(firebase.currentUser?.let { Account(it.uid, it.email.orEmpty()) })
        }
        auth?.addAuthStateListener(listener)
        return { auth?.removeAuthStateListener(listener) }
    }
    suspend fun perform(action: AuthAction, email: String, password: String) {
        val service = requireNotNull(auth) { "Firebase nie jest skonfigurowany." }
        when(action) {
            AuthAction.SIGN_IN -> service.signInWithEmailAndPassword(email, password).await()
            AuthAction.REGISTER -> service.createUserWithEmailAndPassword(email, password).await()
            AuthAction.RESET_PASSWORD -> service.sendPasswordResetEmail(email).await()
        }
    }
    fun signOut() { auth?.signOut() }
}

fun authErrorMessage(error: Exception): String = when(error) {
    is FirebaseNetworkException -> "Nie udało się połączyć z Firebase. Sprawdź internet i spróbuj ponownie."
    is FirebaseTooManyRequestsException -> "Zbyt wiele prób. Spróbuj ponownie za chwilę."
    is FirebaseAuthWeakPasswordException -> "Hasło nie spełnia wymagań. Użyj co najmniej 6 znaków."
    is FirebaseAuthUserCollisionException -> "Nie można utworzyć konta z tym adresem. Spróbuj się zalogować lub zresetować hasło."
    is FirebaseAuthInvalidCredentialsException, is FirebaseAuthInvalidUserException -> "Nieprawidłowy adres e-mail lub hasło."
    is FirebaseAuthException -> when(error.errorCode) {
        "ERROR_OPERATION_NOT_ALLOWED" -> "Logowanie e-mailem nie zostało jeszcze włączone w projekcie Firebase."
        "ERROR_INVALID_API_KEY", "ERROR_APP_NOT_AUTHORIZED" -> "Konfiguracja Firebase nie pasuje do aplikacji."
        else -> "Nie udało się wykonać operacji na koncie. Spróbuj ponownie."
    }
    else -> "Nie udało się wykonać operacji na koncie. Spróbuj ponownie."
}
