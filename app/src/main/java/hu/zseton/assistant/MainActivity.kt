package hu.zseton.assistant

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import hu.zseton.assistant.ui.MainViewModel
import hu.zseton.assistant.ui.screens.ChatScreen
import hu.zseton.assistant.ui.screens.InventoryScreen
import hu.zseton.assistant.ui.screens.SettingsScreen
import hu.zseton.assistant.ui.screens.TasksScreen
import java.io.File
import hu.zseton.assistant.ui.theme.AccentPrimary
import hu.zseton.assistant.ui.theme.AssistantTheme
import hu.zseton.assistant.ui.theme.BgDark
import hu.zseton.assistant.ui.theme.SurfaceDark
import hu.zseton.assistant.ui.theme.SurfaceElevated
import hu.zseton.assistant.ui.theme.TextSecondary

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var speechRecognizer: SpeechRecognizer? = null
    private val isListeningVoice = mutableStateOf(false)

    // Pending camera / gallery capture state
    private var pendingPhotoUri: Uri? = null
    private var pendingPhotoTarget: String = "inventory" // "inventory" or "chat"
    private var pendingInventoryLocation: String = "Spájz"
    private var pendingChatCaption: String = ""

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCameraInternal()
        else viewModel.showMessage("A fotózáshoz kamera engedély szükséges.")
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingPhotoUri
        if (success && uri != null) {
            if (pendingPhotoTarget == "chat") {
                viewModel.sendChatPhoto(uri, pendingChatCaption)
            } else {
                viewModel.analyzeInventoryPhotoUri(pendingInventoryLocation, uri)
            }
        }
    }

    private val pickGalleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.analyzeInventoryPhotoUri(pendingInventoryLocation, uri)
        }
    }

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val grantedCount = results.values.count { it }
        viewModel.showMessage("$grantedCount / ${results.size} engedély megadva.")
        viewModel.syncMonitorService()
    }

    private val bgLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.showMessage(
            if (granted) "Háttér GPS engedélyezve."
            else "Állítsd a helymeghatározást 'Mindig engedélyezve' módra."
        )
        viewModel.syncMonitorService()
    }

    private val googleAccountPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val email = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            if (!email.isNullOrBlank()) {
                viewModel.updateSettings { it.copy(googleEmail = email) }
                viewModel.showMessage("Google fiók kiválasztva: $email")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        val tabs = listOf(
            NavTab("Chat", Icons.Rounded.ChatBubbleOutline),
            NavTab("Feladatok", Icons.Rounded.CheckCircleOutline),
            NavTab("Készlet", Icons.Rounded.Inventory2),
            NavTab("Beállítások", Icons.Rounded.Settings)
        )

        setContent {
            AssistantTheme {
                var selectedTab by remember { mutableIntStateOf(0) }
                val snackbarHostState = remember { SnackbarHostState() }
                val snackbarMsg by viewModel.snackbarMessage.collectAsState()
                val tasks by viewModel.tasks.collectAsState()
                val activeTasksCount = tasks.count { it.enabled }

                LaunchedEffect(snackbarMsg) {
                    if (!snackbarMsg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(snackbarMsg!!)
                        viewModel.clearSnackbar()
                    }
                }

                Scaffold(
                    containerColor = BgDark,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        NavigationBar(containerColor = SurfaceDark) {
                            tabs.forEachIndexed { index, tab ->
                                NavigationBarItem(
                                    selected = selectedTab == index,
                                    onClick = { selectedTab = index },
                                    icon = {
                                        if (index == 1 && activeTasksCount > 0) {
                                            BadgedBox(badge = { Badge { Text("$activeTasksCount") } }) {
                                                Icon(tab.icon, contentDescription = tab.label)
                                            }
                                        } else {
                                            Icon(tab.icon, contentDescription = tab.label)
                                        }
                                    },
                                    label = { Text(tab.label, maxLines = 1) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = AccentPrimary,
                                        selectedTextColor = AccentPrimary,
                                        unselectedIconColor = TextSecondary,
                                        unselectedTextColor = TextSecondary,
                                        indicatorColor = SurfaceElevated
                                    )
                                )
                            }
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        when (selectedTab) {
                            0 -> ChatScreen(
                                viewModel = viewModel,
                                isListeningVoice = isListeningVoice.value,
                                onStartVoiceInput = { toggleVoiceRecognition() },
                                onTakeChatPhoto = { caption -> startCameraForChat(caption) }
                            )
                            1 -> TasksScreen(viewModel = viewModel)
                            2 -> InventoryScreen(
                                viewModel = viewModel,
                                onTakeInventoryPhoto = { loc -> startCameraForInventory(loc) },
                                onPickInventoryGallery = { loc ->
                                    pendingInventoryLocation = loc
                                    pickGalleryLauncher.launch("image/*")
                                }
                            )
                            3 -> SettingsScreen(
                                viewModel = viewModel,
                                onPickGoogleAccount = { pickGoogleAccount() },
                                onRequestStandardPermissions = { requestStandardPermissions() },
                                onRequestBackgroundLocation = { requestBackgroundLocation() }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        speechRecognizer = null
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data
                if (data != null && data.scheme == "hu.zseton.assistant" && data.host == "oauth2redirect") {
                    viewModel.handleGoogleRedirect(data)
                }
            }
            Intent.ACTION_SEND -> {
                if (intent.type == "text/plain") {
                    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                    if (!sharedText.isNullOrBlank()) {
                        viewModel.importSharedTextAsNote(subject, sharedText)
                    }
                }
            }
            Intent.ACTION_ASSIST -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    toggleVoiceRecognition()
                }
            }
        }
    }

    private fun startCameraForInventory(location: String) {
        pendingPhotoTarget = "inventory"
        pendingInventoryLocation = location
        requestOrLaunchCamera()
    }

    private fun startCameraForChat(caption: String) {
        pendingPhotoTarget = "chat"
        pendingChatCaption = caption
        requestOrLaunchCamera()
    }

    private fun requestOrLaunchCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraInternal()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCameraInternal() {
        try {
            val file = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            pendingPhotoUri = uri
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            viewModel.showMessage("Kamera indítási hiba: ${e.message}")
        }
    }

    private fun pickGoogleAccount() {
        try {
            val intent = AccountManager.newChooseAccountIntent(
                null,
                null,
                arrayOf("com.google"),
                null,
                null,
                null,
                null
            )
            googleAccountPickerLauncher.launch(intent)
        } catch (_: Exception) {
            viewModel.showMessage("Nem található Google fiók a készüléken.")
        }
    }

    private fun requestStandardPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionsLauncher.launch(perms.toTypedArray())
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                viewModel.showMessage("Előbb engedélyezd az alap GPS-t.")
                requestStandardPermissions()
                return
            }
            bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            viewModel.showMessage("A háttér GPS aktív.")
        }
    }

    private fun toggleVoiceRecognition() {
        if (isListeningVoice.value) {
            speechRecognizer?.stopListening()
            isListeningVoice.value = false
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            viewModel.showMessage("A beszédfelismerés nem érhető el.")
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { isListeningVoice.value = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { isListeningVoice.value = false }
                override fun onError(error: Int) {
                    isListeningVoice.value = false
                }
                override fun onResults(results: Bundle?) {
                    isListeningVoice.value = false
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!spoken.isNullOrBlank()) {
                        viewModel.sendChatMessage(spoken)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hu-HU")
        }
        speechRecognizer?.startListening(intent)
        isListeningVoice.value = true
    }
}
