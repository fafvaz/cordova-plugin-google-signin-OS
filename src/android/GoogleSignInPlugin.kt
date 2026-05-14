package com.devapps

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.SharedPreferences
import androidx.annotation.NonNull
import com.google.android.gms.auth.api.identity.BeginSignInRequest
import com.google.android.gms.auth.api.identity.BeginSignInResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.SignInClient
import com.google.android.gms.auth.api.identity.SignInCredential
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import org.apache.cordova.*
import org.json.JSONException
import org.json.JSONObject
import java.util.Date

class GoogleSignInPlugin : CordovaPlugin() {

    private companion object {
        private const val RC_SIGN_IN = 101
        private const val RC_ONE_TAP = 102
    }

    private var account: GoogleSignInAccount? = null
    private lateinit var mAuth: FirebaseAuth

    private var mOneTapSigninClient: SignInClient? = null
    private var mSiginRequest: BeginSignInRequest? = null

    private lateinit var mContext: Context
    private lateinit var mCurrentActivity: Activity
    private var mCallbackContext: CallbackContext? = null

    override fun initialize(cordova: CordovaInterface, webView: CordovaWebView) {
        super.initialize(cordova, webView)
        mCurrentActivity = this.cordova.activity
        mAuth = FirebaseAuth.getInstance()
        mContext = this.cordova.activity.applicationContext
        FirebaseApp.initializeApp(mContext)
        checkIfOneTapSignInCoolingPeriodShouldBeReset()
    }

    @Throws(JSONException::class)
    override fun execute(action: String, args: JSONArray, callbackContext: CallbackContext): Boolean {
        mCallbackContext = callbackContext

        when (action) {
            Constants.CORDOVA_ACTION_ONE_TAP_LOGIN -> {
                oneTapLogin(callbackContext)
                return true
            }
            Constants.CORDOVA_ACTION_IS_SIGNEDIN -> {
                isSignedIn(callbackContext)
                return true
            }
            Constants.CORDOVA_ACTION_DISCONNECT -> {
                disconnect(callbackContext)
                return true
            }
            Constants.CORDOVA_ACTION_SIGNIN -> {
                signIn(callbackContext)
                return true
            }
            Constants.CORDOVA_ACTION_SIGNOUT -> {
                signOut(callbackContext)
                return true
            }
        }
        return false
    }

    private fun oneTapLogin(callbackContext: CallbackContext) {
        mCallbackContext = callbackContext
        processOneTap()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == RC_SIGN_IN) {
            val task = GoogleSignIn.getSignedInAccountFromIntent(data)
            try {
                account = task.getResult(ApiException::class.java)
                firebaseAuthWithGoogle(account?.idToken)
            } catch (ex: Exception) {
                println("Google sign in failed: $ex")
                mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
            }
        } else if (requestCode == RC_ONE_TAP) {
            try {
                val credential = mOneTapSigninClient?.getSignInCredentialFromIntent(data)
                firebaseAuthWithGoogle(credential?.googleIdToken)
            } catch (ex: ApiException) {
                val errorMessage = when (ex.statusCode) {
                    CommonStatusCodes.CANCELED -> {
                        "One Tap Signin was denied by the user."
                        beginOneTapSigninCoolingPeriod()
                    }
                    else -> ex.localizedMessage ?: ex.message
                }
                mCallbackContext?.error(getErrorMessageInJsonString(errorMessage))
            } catch (ex: Exception) {
                mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
            }
        }
    }

    private fun isSignedIn(callbackContext: CallbackContext) {
        val isSignedIn = (account != null || mAuth.currentUser != null)
        callbackContext.success(getSuccessMessageInJsonString(isSignedIn.toString()))
    }

    private fun disconnect(callbackContext: CallbackContext) {
        callbackContext.error(getErrorMessageInJsonString("Not available on Android."))
    }

    private fun signIn(callbackContext: CallbackContext) {
        mCallbackContext = callbackContext
        signIn()
    }

    private fun signOut(callbackContext: CallbackContext) {
        mCallbackContext = callbackContext
        signOut()
    }

    private fun signIn() {
        cordova.setActivityResultCallback(this)
        val gso = getGoogleSignInOptions()
        val mGoogleSignInClient = GoogleSignIn.getClient(mContext, gso)
        val signInIntent = mGoogleSignInClient.signInIntent
        mCurrentActivity.startActivityForResult(signInIntent, RC_SIGN_IN)
    }

    private fun processOneTap() {
        checkIfOneTapSignInCoolingPeriodShouldBeReset()
        val sharedPreferences = getSharedPreferences()
        val shouldShowOneTapUI = sharedPreferences.getBoolean(Constants.PREF_SHOW_ONE_TAP_UI, true)

        if (shouldShowOneTapUI) {
            cordova.setActivityResultCallback(this)
            mOneTapSigninClient = Identity.getSignInClient(mContext)
            mSiginRequest = BeginSignInRequest.builder()
                .setPasswordRequestOptions(BeginSignInRequest.PasswordRequestOptions.builder().build())
                .setGoogleIdTokenRequestOptions(
                    BeginSignInRequest.GoogleIdTokenRequestOptions.builder()
                        .setSupported(true)
                        .setFilterByAuthorizedAccounts(false)
                        .setServerClientId(this.cordova.activity.getResources().getString(getAppResource("default_client_id", "string")))
                        .build()
                )
                .setAutoSelectEnabled(true)
                .build()

            mOneTapSigninClient?.beginSignIn(mSiginRequest!!)
                ?.addOnSuccessListener { beginSignInResult: BeginSignInResult ->
                    try {
                        mCurrentActivity.startIntentSenderForResult(
                            beginSignInResult.pendingIntent.intentSender,
                            RC_ONE_TAP, null, 0, 0, 0
                        )
                    } catch (ex: IntentSender.SendIntentException) {
                        ex.printStackTrace()
                        mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
                    }
                }
                ?.addOnFailureListener { ex ->
                    mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
                }
        } else {
            mCallbackContext?.error(getErrorMessageInJsonString("One Tap Signin was denied by the user."))
        }
    }

    private fun signOut() {
        val gso = getGoogleSignInOptions()
        val mGoogleSignInClient = GoogleSignIn.getClient(mContext, gso)
        mGoogleSignInClient.signOut().addOnCompleteListener { task ->
            if (task.isSuccessful) {
                account = null
                mCallbackContext?.success(getSuccessMessageInJsonString("Logged out"))
                mAuth.signOut()
            }
        }.addOnFailureListener { ex ->
            mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
        }
    }

    private fun firebaseAuthWithGoogle(googleIdToken: String?) {
        if (googleIdToken == null) {
            mCallbackContext?.error(getErrorMessageInJsonString("ID Token is null"))
            return
        }
        val credentials = GoogleAuthProvider.getCredential(googleIdToken, null)
        mAuth.signInWithCredential(credentials).addOnCompleteListener { task ->
            if (task.isSuccessful) {
                val user = mAuth.currentUser
                user?.getIdToken(false)?.addOnSuccessListener { getTokenResult ->
                    try {
                        val userInfo = JSONObject().apply {
                            put("id", user.uid)
                            put("display_name", user.displayName)
                            put("email", user.email)
                            put("photo_url", user.photoUrl?.toString())
                            put("id_token", getTokenResult.token)
                        }
                        mCallbackContext?.success(getSuccessMessageForOneTapLogin(userInfo))
                    } catch (ex: Exception) {
                        mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
                    }
                }?.addOnFailureListener { ex ->
                    mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
                }
            }
        }.addOnFailureListener { ex ->
            mCallbackContext?.error(getErrorMessageInJsonString(ex.message))
        }
    }

    private fun getGoogleSignInOptions(): GoogleSignInOptions {
        return GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(this.cordova.activity.getResources().getString(getAppResource("default_client_id", "string")))
            .requestEmail()
            .build()
    }

    private fun getAppResource(name: String, type: String): Int {
        return cordova.activity.resources.getIdentifier(name, type, cordova.activity.packageName)
    }

    private fun beginOneTapSigninCoolingPeriod() {
        val sharedPreferences = getSharedPreferences()
        val preferences = sharedPreferences.edit()
        preferences.putBoolean(Constants.PREF_SHOW_ONE_TAP_UI, false)
        preferences.putLong(Constants.PREF_COOLING_START_TIME, Date().time)
        preferences.apply()
    }

    private fun checkIfOneTapSignInCoolingPeriodShouldBeReset() {
        val sharedPreferences = getSharedPreferences()
        val now = Date()
        val coolingStartTime = sharedPreferences.getLong(Constants.PREF_COOLING_START_TIME, now.time)

        val daysApart = ((now.time - coolingStartTime) / (1000 * 60 * 60 * 24L)).toInt()
        if (daysApart >= 1) {
            val preferences = sharedPreferences.edit()
            preferences.putBoolean(Constants.PREF_SHOW_ONE_TAP_UI, true)
            preferences.putLong(Constants.PREF_COOLING_START_TIME, 0L)
            preferences.apply()
        }
    }

    private fun getSuccessMessageForOneTapLogin(userInfo: JSONObject): String {
        return try {
            val response = JSONObject()
            response.put(Constants.JSON_STATUS, Constants.JSON_SUCCESS)
            response.put(Constants.JSON_MESSAGE, userInfo)
            response.toString()
        } catch (e: JSONException) {
            "{\"status\": \"error\", \"message\": \"JSON error while building the response\"}"
        }
    }

    private fun getSuccessMessageInJsonString(message: String): String {
        return try {
            val response = JSONObject()
            response.put(Constants.JSON_STATUS, Constants.JSON_SUCCESS)
            response.put(Constants.JSON_MESSAGE, message)
            response.toString()
        } catch (e: JSONException) {
            "{\"status\": \"error\", \"message\": \"JSON error while building the response\"}"
        }
    }

    private fun getErrorMessageInJsonString(errorMessage: String?): String {
        return try {
            val response = JSONObject()
            response.put(Constants.JSON_STATUS, Constants.JSON_ERROR)
            response.put(Constants.JSON_MESSAGE, errorMessage)
            response.toString()
        } catch (e: JSONException) {
            "{\"status\": \"error\", \"message\": \"JSON error while building the response\"}"
        }
    }

    private fun getSharedPreferences(): SharedPreferences {
        return mContext.getSharedPreferences(Constants.PREF_FILENAME, Context.MODE_PRIVATE)
    }
}