package com.mca.rho

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.view.View
import android.view.inputmethod.EditorInfo

class InitActivity: RhoActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appState: Int = AndroidLocalStorage(applicationContext).getAppState()

        if (appState == 0) {

            startActivity(Intent(this, MasterActivity::class.java))

        } else {

            startActivity(Intent(this, AuthActivity::class.java))

        }

    }

    override fun onStop() {
        super.onStop()

        finish()

    }


}

class MasterActivity: RhoActivity() {

    private var isExit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.auth_activity)
        findViewById<TextView>(R.id.title).setText(R.string.welcome_to_rho)
        findViewById<TextView>(R.id.description).setText(R.string.introduction)
        findViewById<View>(R.id.password).visibility = View.GONE
        findViewById<View>(R.id.errorView).visibility = View.GONE

        val nextButton: Button = findViewById(R.id.next)

        nextButton.setOnClickListener {

            isExit = true;
            startActivity(Intent(this, SetupActivity::class.java))

        }

    }

    override fun onStop() {
        super.onStop()

        if(isExit) { finish() }

    }

}

class SetupActivity: RhoActivity() {

    private var exitFlag: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?){
        super.onCreate(savedInstanceState)
        setContentView(R.layout.auth_activity)
        findViewById<TextView>(R.id.title).setText(R.string.set_app_password)
        findViewById<TextView>(R.id.description).setText(R.string.password_guidance)
        findViewById<EditText>(R.id.password).setAutofillHints("newPassword")

        val nextButton: Button = findViewById(R.id.next)
        val inputPassword: EditText = findViewById(R.id.password)
        val errorText: TextView = findViewById(R.id.errorView)
        inputPassword.setOnEditorActionListener { _, action, _ ->
            action == EditorInfo.IME_ACTION_DONE && nextButton.performClick()
        }


        nextButton.setOnClickListener {

            if(inputPassword.length() >= 4 && " " !in inputPassword.text.toString()) {

                //INITIALIZE DB FOR FIRST TIME
                MasterDb(applicationContext).use { it.writableDatabase }

                //APP STATE SET TO 1 AS USER ENTERED A PASSWORD(CONNECTED)
                AndroidLocalStorage(applicationContext).saveAppState(1)
                AndroidLocalStorage(applicationContext).savePassword(inputPassword.text.toString())

                AppSession.unlocked = true
                exitFlag = true; startActivity(Intent(this, UserActivity::class.java))

            } else if(inputPassword.length() < 4) {

                val errorTxt = "Use at least four characters."
                errorText.text = errorTxt

            } else if(" " in inputPassword.text.toString()) {

                val errorTxt = "Remove spaces from your password."
                errorText.text = errorTxt

            }

        }

    }

    override fun onStop() {
        super.onStop()

        if(exitFlag) { finish() }

    }

}

class AuthActivity: RhoActivity() {

    private var exitFlag: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.auth_activity)

        val nextButton: Button = findViewById(R.id.next)
        val inputPassword: EditText = findViewById(R.id.password)
        val errorText: TextView = findViewById(R.id.errorView)
        inputPassword.setOnEditorActionListener { _, action, _ ->
            action == EditorInfo.IME_ACTION_DONE && nextButton.performClick()
        }

        val pass: String? = AndroidLocalStorage(applicationContext).getPassword()
        nextButton.setOnClickListener {

            if(inputPassword.length() >= 4 && ' ' !in inputPassword.text.toString() && (inputPassword.text.toString() == pass)) {

                AppSession.unlocked = true
                exitFlag = true
                startActivity(Intent(this, UserActivity::class.java))

            } else if(inputPassword.length() < 4) {

                val errorTxt = "Use at least four characters."
                errorText.text = errorTxt

            } else if(' ' in inputPassword.text.toString()) {

                val errorTxt = "Remove spaces from your password."
                errorText.text = errorTxt

            } else if(inputPassword.text.toString() != pass) {

                val errorTxt = "Incorrect password!"
                errorText.text = errorTxt

            }

        }

    }

    override fun onStop() {
        super.onStop()

        if(exitFlag) { finish() }

    }

}
