package com.example.vulcan

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import androidx.lifecycle.lifecycleScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.launch
import com.facebook.CallbackManager
import com.facebook.FacebookCallback
import com.facebook.FacebookException
import com.facebook.login.LoginManager
import com.facebook.login.LoginResult
import com.google.firebase.auth.FacebookAuthProvider
import com.google.firebase.auth.FirebaseAuthUserCollisionException

class MainActivity : AppCompatActivity() {

    private lateinit var tvCrearCuenta : TextView
    private lateinit var dbHelper : DatabaseHelper
    private lateinit var etCorreo : EditText
    private lateinit var etContrasenia : EditText
    private lateinit var btnLogin : TextView
    private lateinit var auth : FirebaseAuth
    private lateinit var credentialManager: CredentialManager
    private lateinit var btnGoogle : ImageButton

    // ---- SENSOR DE LUZ ----
    private val sensorManager by lazy { getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    private val sensorLuz by lazy { sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) }
    private var temaClaro: Boolean? = null   // null = aún no se ha aplicado ningún tema

    // Facebook
    private lateinit var btnFacebook : View
    private val callbackManager = CallbackManager.Factory.create()

    companion object {
        private const val UMBRAL_OSCURO = 30f   // lux: por debajo de esto -> tema oscuro
        private const val UMBRAL_CLARO = 100f   // lux: por encima de esto -> tema claro
    }

    private val listenerLuz = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val lux = event.values[0]
            when {
                lux >= UMBRAL_CLARO && temaClaro != true -> aplicarTema(true)
                lux <= UMBRAL_OSCURO && temaClaro != false -> aplicarTema(false)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Si ya hay una sesión iniciada, salta directo a las notas
        if (SesionManager.haySesion(this)) {
            val intent = Intent(this, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
            return
        }

        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        tvCrearCuenta = findViewById(R.id.tvCrearCuenta)
        etCorreo = findViewById(R.id.etCorreo)
        etContrasenia = findViewById(R.id.etContrasenia)
        btnLogin = findViewById(R.id.btnLogin)
        dbHelper = DatabaseHelper.getInstance(this)

        btnGoogle = findViewById(R.id.btnGoogle)
        auth = FirebaseAuth.getInstance()
        credentialManager = CredentialManager.create(this)

        btnFacebook = findViewById(R.id.btnFacebook)
        configurarFacebook()

        btnFacebook.setOnClickListener {
            iniciarSesionFacebook()
        }

        // Crear evento para abrir la actividad de registro
        tvCrearCuenta.setOnClickListener {
            val intent = Intent(this, RegistroActivity::class.java)
            startActivity(intent)
        }

        btnLogin.setOnClickListener {
            iniciarSesion()
        }

        btnGoogle.setOnClickListener {
            iniciarSesionGoogle()
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
    }

    // ---- CICLO DE VIDA: registrar y liberar el sensor ----
    override fun onResume() {
        super.onResume()
        sensorLuz?.let {
            sensorManager.registerListener(listenerLuz, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(listenerLuz)
    }

    // ---- CAMBIO DE TEMA SEGÚN LA LUZ ----
    private fun aplicarTema(claro: Boolean) {
        temaClaro = claro

        val fondo = findViewById<View>(R.id.fondo)
        val titulo = findViewById<TextView>(R.id.tvTitulo)
        val card = findViewById<View>(R.id.layoutCard)
        val tvInicio = findViewById<TextView>(R.id.tvInicioSesion)
        val tvOtra = findViewById<TextView>(R.id.tvOtraForma)

        if (claro) {
            fondo.setBackgroundColor(Color.parseColor("#F5EDED"))
            titulo.setTextColor(Color.parseColor("#9A2C2C"))
            card.setBackgroundResource(R.drawable.gradient_cardview_claro)
            val texto = Color.parseColor("#2B1B1B")
            tvInicio.setTextColor(texto)
            tvOtra.setTextColor(texto)
            btnLogin.setTextColor(texto)
            tvCrearCuenta.setTextColor(Color.parseColor("#9A2C2C"))
        } else {
            fondo.setBackgroundColor(Color.parseColor("#211B1B"))
            titulo.setTextColor(Color.parseColor("#9A2C2C"))
            card.setBackgroundResource(R.drawable.gradient_cardview)
            tvInicio.setTextColor(Color.WHITE)
            tvOtra.setTextColor(Color.WHITE)
            btnLogin.setTextColor(Color.WHITE)
            tvCrearCuenta.setTextColor(Color.parseColor("#F88787"))
        }

        // Iconos de la barra de estado legibles en cada tema
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = claro
    }

    //METODO PARA INICIAR SESION
    private fun iniciarSesion() {
        val correo = etCorreo.text.toString().trim()
        val pass = etContrasenia.text.toString()

        if(correo.isEmpty() || pass.isEmpty()){
            Toast.makeText(this, "Completa todos los campos", Toast.LENGTH_SHORT).show()
            return
        }

        val usuarioId = dbHelper.iniciarSesion(correo, pass)

        if(usuarioId != null){
            SesionManager.guardar(this, usuarioId)
            Toast.makeText(this, "Bienvenido", Toast.LENGTH_SHORT).show()

            val intent = Intent(this, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
        }else{
            Toast.makeText(this, "Correo o contraseña incorrectos", Toast.LENGTH_SHORT).show()
        }
    }

    // 3. MÉTODO PARA AUTENTICAR FIREBASE
    private fun autenticarFirebase(idToken: String){

        val credencialFirebase = GoogleAuthProvider.getCredential(idToken, null)

        auth.signInWithCredential(credencialFirebase).addOnCompleteListener(this) {

                inicio ->

            //validar que el inicio de sesion del usuario haya sido correcto
            if (inicio.isSuccessful) {
                //Crear una variable que guarde la informacion del usuario
                val usuario = auth.currentUser
                val usuarioIdLocal = dbHelper.obtenerOCrearUsuarioGoogle(
                    correo = usuario?.email,
                    nombre = usuario?.displayName
                )

                if (usuarioIdLocal != null) {
                    SesionManager.guardar(this, usuarioIdLocal)
                    Toast.makeText(
                        this,
                        "Bienvenido ${usuario?.displayName ?: usuario?.email}",
                        Toast.LENGTH_SHORT
                    ).show()
                    val intent = Intent(this, HomeActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                    startActivity(intent)
                    finish()
                } else {
                    btnGoogle.isEnabled = true
                    Toast.makeText(
                        this,
                        "No se pudo vincular la cuenta de Google en local",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                btnGoogle.isEnabled = true
                // Guarda el detalle del error de Firebase en Logcat
                Log.e("VulcanGoogle", "Firebase: ${inicio.exception?.message}", inicio.exception)
                Toast.makeText(this, "Error al iniciar con Firebase", Toast.LENGTH_SHORT).show()
            }
        }

    }

    // 4. MÉTODO PARA PROCESAR LA CREDENCIAL
    private fun procesarCredencial(credential: Credential){

        if(credential is CustomCredential && credential.type ==
            GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL){

            try {
                //Crear una variable que permite identificar la credencial del usuario
                val credencialGoogle = GoogleIdTokenCredential.createFrom(
                    credential.data
                )

                autenticarFirebase(credencialGoogle.idToken)

            } catch (e : GoogleIdTokenParsingException){
                btnGoogle.isEnabled = true
                Toast.makeText(this, "Credenciales incorrectas", Toast.LENGTH_SHORT).show()
            }
        } else {
            btnGoogle.isEnabled = true
            Toast.makeText(this, "No se recibió una credencial de Google válida", Toast.LENGTH_SHORT).show()
        }
    }

    // 5. MÉTODO PARA INICIAR SESIÓN CON GOOGLE
    private fun iniciarSesionGoogle(){
        btnGoogle.isEnabled = false

        val inicioGoogle = GetSignInWithGoogleOption.Builder(
            getString(R.string.default_web_client_id)).build()

        val solicitud = GetCredentialRequest.Builder()
            .addCredentialOption(inicioGoogle)
            .build()

        lifecycleScope.launch {
            try {

                //Verificar si las credenciales del usuario pueden ser utilizadas
                val resultado = credentialManager.getCredential(
                    context = this@MainActivity,
                    request = solicitud
                )

                //Procesar credenciales para ver si el usuario entra o no entra
                procesarCredencial(resultado.credential)

            } catch (e : GetCredentialException) {
                btnGoogle.isEnabled = true
                // Muestra el tipo de error y guarda el detalle en Logcat
                Log.e("VulcanGoogle", "Tipo: ${e::class.java.simpleName} - ${e.message}", e)
                Toast.makeText(
                    this@MainActivity,
                    "Error: ${e::class.java.simpleName}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // ---- INICIO DE SESIÓN CON FACEBOOK ----
    private fun configurarFacebook() {
        LoginManager.getInstance().registerCallback(callbackManager,
            object : FacebookCallback<LoginResult> {
                override fun onSuccess(result: LoginResult) {
                    autenticarFirebaseFacebook(result.accessToken.token)
                }

                override fun onCancel() {
                    btnFacebook.isEnabled = true
                    Toast.makeText(this@MainActivity, "Inicio cancelado", Toast.LENGTH_SHORT).show()
                }

                override fun onError(error: FacebookException) {
                    btnFacebook.isEnabled = true
                    Log.e("VulcanFacebook", "Facebook: ${error.message}", error)
                    Toast.makeText(this@MainActivity, "Error con Facebook", Toast.LENGTH_SHORT).show()
                }
            })
    }

    private fun iniciarSesionFacebook() {
        btnFacebook.isEnabled = false
        LoginManager.getInstance().logInWithReadPermissions(
            this, callbackManager, listOf("email", "public_profile")
        )
    }

    private fun autenticarFirebaseFacebook(token: String) {
        val credencial = FacebookAuthProvider.getCredential(token)

        auth.signInWithCredential(credencial).addOnCompleteListener(this) { tarea ->
            if (tarea.isSuccessful) {
                val usuario = auth.currentUser
                // Algunas cuentas de Facebook no comparten correo
                val correo = usuario?.email ?: "${usuario?.uid}@facebook.local"

                val usuarioIdLocal = dbHelper.obtenerOCrearUsuarioGoogle(
                    correo = correo,
                    nombre = usuario?.displayName
                )

                if (usuarioIdLocal != null) {
                    SesionManager.guardar(this, usuarioIdLocal)
                    Toast.makeText(this, "Bienvenido ${usuario?.displayName ?: ""}", Toast.LENGTH_SHORT).show()
                    val intent = Intent(this, HomeActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                    startActivity(intent)
                    finish()
                } else {
                    btnFacebook.isEnabled = true
                    Toast.makeText(this, "No se pudo vincular la cuenta en local", Toast.LENGTH_SHORT).show()
                }
            } else {
                btnFacebook.isEnabled = true
                LoginManager.getInstance().logOut()
                Log.e("VulcanFacebook", "Firebase: ${tarea.exception?.message}", tarea.exception)
                val mensaje = if (tarea.exception is FirebaseAuthUserCollisionException)
                    "Ese correo ya está registrado con otro método (ej. Google)"
                else "Error al iniciar con Firebase"
                Toast.makeText(this, mensaje, Toast.LENGTH_LONG).show()
            }
        }
    }
}