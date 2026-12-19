package com.freeiptv.players.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.core.content.FileProvider
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.data.PersonalBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class BackupAction {
    Save, Restore, PickSave, PickRestore, LocalSave, RestoreFile
}

@Composable
fun BackupControls() {
    val context = LocalContext.current
    val app = context.applicationContext as FreeIptvApp
    val scope = rememberCoroutineScope()
    var action by remember { mutableStateOf<BackupAction?>(null) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var protectBackup by remember { mutableStateOf(false) }
    var restoreFile by remember { mutableStateOf<Uri?>(null) }
    var restoreNeedsPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val directory = remember(app) { File(app.filesDir, "portable-backup") }
    val localBackup = remember(directory) { File(directory, "FreeIPTV-Yedek.fiptv") }
    val oldBackup = remember(app) { File(app.noBackupFilesDir, "local.fiptv") }
    val savedBackup = when {
        localBackup.isFile -> localBackup
        oldBackup.isFile -> oldBackup
        else -> null
    }

    fun dismiss() {
        action = null
        password = ""
        confirm = ""
        protectBackup = false
        restoreFile = null
        restoreNeedsPassword = false
    }

    fun prepareRestore(uri: Uri) {
        action = null
        busy = true
        scope.launch {
            try {
                restoreNeedsPassword = withContext(Dispatchers.IO) { PersonalBackup.requiresPassword(app, uri) }
                restoreFile = uri
                action = BackupAction.RestoreFile
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Yedek dosyası tanınmadı veya okunamadı."
            } finally {
                busy = false
            }
        }
    }

    fun transfer(uri: Uri, restore: Boolean, toDevice: Boolean = false) {
        val secret = if (if (restore) restoreNeedsPassword else protectBackup) password else ""
        dismiss()
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when {
                        restore -> PersonalBackup.restore(app, uri, secret)
                        toDevice -> {
                            check(directory.isDirectory || directory.mkdirs())
                            val temp = File.createTempFile("backup-", ".tmp", directory)
                            try {
                                PersonalBackup.write(app, Uri.fromFile(temp), secret)
                                check(temp.renameTo(localBackup))
                            } finally {
                                temp.delete()
                            }
                        }
                        else -> PersonalBackup.write(app, uri, secret)
                    }
                }
                message = when {
                    restore -> "Hesaplar ve tercihler geri yüklendi."
                    toDevice -> "Yedek bu cihaza kaydedildi. İstersen Yedeği paylaş seçeneğini kullan."
                    else -> "Yedek seçtiğin konuma kaydedildi."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = if (restore) when(e){
                    is android.database.sqlite.SQLiteException -> "Yedek veritabanına aktarılamadı. Cihazda yeterli alan ve güncel uygulama sürümü olduğundan emin olun."
                    is IllegalArgumentException -> "Yedek biçimi bu sürümle uyumlu değil veya kayıtları eksik."
                    is java.io.IOException -> if(restoreNeedsPassword) "Şifreli yedek açılamadı. Parolayı ve dosyanın eksiksiz olduğunu kontrol edin." else "Yedek dosyası okunamadı veya eksik."
                    else -> "Yedek aktarılamadı. Mevcut kayıtlar değiştirilmedi."
                }
                else "Yedek kaydedilemedi. Depolama alanını kontrol edin."
            } finally {
                busy = false
            }
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null && action == BackupAction.PickSave) transfer(uri, false)
        else if (action == BackupAction.PickSave) action = BackupAction.Save
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && action == BackupAction.PickRestore) prepareRestore(uri)
        else if (action == BackupAction.PickRestore) action = BackupAction.Restore
    }

    Column {
        Text("Hesaplar ve tercihler")
        TextButton(enabled = !busy, onClick = { action = BackupAction.Save }) { Text("Yedekle") }
        TextButton(enabled = !busy, onClick = { action = BackupAction.Restore }) { Text("Yedekten geri yükle") }
        if (localBackup.isFile) {
            TextButton(enabled = !busy, onClick = {
                try {
                    val uri = FileProvider.getUriForFile(app, app.packageName + ".backup", localBackup)
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri("Free IPTV yedeği", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Free IPTV yedeğini paylaş"))
                } catch (e: RuntimeException) {
                    message = "Bu cihazda paylaşım ekranı açılamadı. Yedeğin cihazda duruyor."
                }
            }) { Text("Yedeği paylaş") }
        }
        if (busy || message.isNotEmpty()) Text(if (busy) "İşlem sürüyor…" else message)
    }

    val selectedAction = action
    if (selectedAction == BackupAction.LocalSave) {
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text("Yedeği bu cihaza kaydet") },
            text = { Text("Dosya bu cihazdaki önceki yedeğin yerini alır. Uygulama kaldırılırsa uygulama içindeki kopya silinir.") },
            confirmButton = {
                TextButton(onClick = { transfer(Uri.fromFile(localBackup), false, toDevice = true) }) { Text("Kaydet") }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text("Vazgeç") } }
        )
    } else if (selectedAction == BackupAction.RestoreFile) {
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text("Yedeği geri yükle") },
            text = {
                Column {
                    Text("Bu yedek mevcut hesapların, kanalların ve tercihlerin yerini alacak.")
                    if (restoreNeedsPassword) {
                        OutlinedTextField(password, { password = it }, label = { Text("Yedek parolası") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !restoreNeedsPassword || password.isNotEmpty(), onClick = {
                    restoreFile?.let { transfer(it, true) }
                }) { Text("Geri yükle") }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text("Vazgeç") } }
        )
    } else if (selectedAction == BackupAction.Save || selectedAction == BackupAction.Restore) {
        val restore = selectedAction == BackupAction.Restore
        val ready = restore || !protectBackup || (password.length >= 8 && confirm == password)
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(if (restore) "Yedekten geri yükle" else "Kişisel yedek oluştur") },
            text = {
                Column {
                    if (restore) {
                        Text("Bir yedek dosyası seç.")
                        savedBackup?.let { file ->
                            TextButton(onClick = { prepareRestore(Uri.fromFile(file)) }) { Text("Cihazdaki yedeği kullan") }
                        }
                    } else {
                        Text(if (protectBackup) "En az 8 karakterli bir parola yazıp tekrar gir."
                            else "Parolasız yedek IPTV giriş bilgilerini içerebilir. Dosyayı kendinde sakla.")
                        TextButton(onClick = {
                            protectBackup = !protectBackup
                            password = ""
                            confirm = ""
                        }) { Text(if (protectBackup) "Parolasız kaydet" else "Parola ekle (isteğe bağlı)") }
                        if (protectBackup) {
                            OutlinedTextField(password, { password = it }, label = { Text("Yedek parolası") },
                                singleLine = true, visualTransformation = PasswordVisualTransformation())
                            OutlinedTextField(confirm, { confirm = it }, label = { Text("Parolayı tekrarla") },
                                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                                isError = confirm.isNotEmpty() && confirm != password)
                            if (confirm.isNotEmpty() && confirm != password) Text("Parolalar eşleşmiyor.")
                        }
                        TextButton(enabled = ready, onClick = { action = BackupAction.LocalSave }) { Text("Bu cihaza kaydet") }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = ready, onClick = {
                    action = if (restore) BackupAction.PickRestore else BackupAction.PickSave
                    try {
                        if (restore) open.launch(arrayOf("*/*"))
                        else create.launch("FreeIPTV-Yedek.fiptv")
                    } catch (e: RuntimeException) {
                        message = "Android dosya seçicisi açılamadı."
                        if (restore) {
                            if (savedBackup != null) prepareRestore(Uri.fromFile(savedBackup))
                            else action = BackupAction.Restore
                        } else action = BackupAction.LocalSave
                    }
                }) { Text(if (restore) "Yedek seç" else "Konum seç") }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text("Vazgeç") } }
        )
    }
}

