package com.freeiptv.players.cloud

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.freeiptv.players.service.PhoneAddServer

@Composable internal fun AccountUI(account:FreeAccount,en:Boolean){
    val visible by account.visible.collectAsState()
    if(!visible)return
    val state by account.status.collectAsState()
    val pending by account.incoming.collectAsState()
    var mail by remember{mutableStateOf("")}
    var pass by remember{mutableStateOf("")}
    var reveal by remember{mutableStateOf(false)}
    var selection by remember(state.conflict){mutableStateOf("")}
    var device by remember{mutableStateOf("TV")}
    var confirm by remember{mutableStateOf(false)}
    fun t(tr:String,eng:String)=if(en)eng else tr
    fun close(){account.cancelQR();account.visible.value=false;account.incoming.value="";pass=""}
    val note=when(state.note){
        "authenticating"->t("Hesap kontrol ediliyor…","Checking account…")
        "playing"->t("Giriş yapıldı. Aktarım için oynatmayı durdur.","Signed in. Stop playback to transfer your playlists.")
        "signed"->t("Giriş yapıldı. Listeler eşitleniyor…","Signed in. Syncing playlists…")
        "waitingForLists"->t("Giriş yapıldı. Henüz liste yok. Diğer cihazda aynı hesapla giriş yapınca listelerin burada otomatik açılır.","Signed in. No playlists yet. Sign in on your other device to load its playlists here automatically.")
        "loadingLists"->t("Liste yükleniyor. Kanallar hazır olduğunda otomatik eşitlenecek.","Loading a playlist. Sync will resume automatically when its channels are ready.")
        "pending"->t("Giriş yapıldı. İlk eşitleme bekliyor.","Signed in. Initial sync pending.")
        "verify"->t("E-postana gelen doğrulama bağlantısını aç, sonra giriş yap.","Verify your email, then sign in.")
        "login"->t("FreeIPTV e-posta adresini ve parolanı kontrol et. Diğer cihazında oturum açıksa QR ile eşleştirebilirsin.","Check your FreeIPTV email and password. If signed in elsewhere, you can pair via QR.")
        "config"->t("Hesap hizmeti henüz etkinleştirilmedi.","Account service not configured.")
        "revoked"->t("Cihazın erişimi kaldırıldı.","Access revoked.")
        "used"->t("Bu hesap zaten var. Giriş yap.","Account exists. Sign in.")
        "synced"->if(state.compact)t("Eşitlendi · IPTV girişleri ve kişisel kayıtlar korundu. Film ve diziler sunucudan yenilenebilir.","Synced · IPTV logins and personal data saved. Movies and series can reload from the provider.") else t("Eşitlendi","Synced")
        "tooLarge"->t("Sunucu liste boyutunu kabul etmedi. Kayıtların cihazda.","The service rejected the upload size. Your data is on this device.")
        "stillLarge"->t("Listeler görseller olmadan da buluta sığmadı. Kayıtların bu cihazda korundu. Tümünü taşımak için şifreli yedek dosyasını kullan.","Playlists exceed the cloud limit even without artwork. Your data was kept on this device. Use an encrypted backup file for a complete transfer.")
        "paired"->t("Cihaz bağlandı","Device linked")
        "guest"->t("Misafir moduna dönüldü","Guest mode")
        "recoveryPaused"->t("Önceki cihaz kopyası geri alındı. Bulut eşitlemesi duraklatıldı.","Previous device copy restored. Cloud sync is paused.")
        "conflict"->t("Cihaz ve bulut kopyaları farklı. Listeler birleştirilmez. Hangi kopya korunsun?","This device and the cloud differ. Playlists will not merge. Choose which copy to keep.")
        "pairing"->t("Eşleştirme kodu hazırlanıyor…","Preparing the pairing code…")
        "waiting"->t("FreeIPTV hesabının açık olduğu iPhone’un kamerasıyla tara. Ekranlardaki ilk kod aynıysa iPhone’da cihaza izin ver.","Scan with the camera on your signed-in iPhone. If the first codes match, approve this device on your iPhone.")
        "pairService"->t("Eşleştirme başlatılamadı. Cihazın tarih ve saatini kontrol et.","Could not start pairing. Check this device’s date and time.")
        "pairDisabled"->t("QR ile eşleştirme sunucuda kapalı. FreeIPTV e-posta adresinle giriş yap.","QR sign-in is disabled on the server. Sign in with your FreeIPTV email.")
        "verifyPair"->t("Eşleştirme onayı eksik. Yerel listelerin korundu. Çıkış yapıp tekrar eşleştir.","Pairing needs confirmation. Your local playlists are safe. Sign out and pair again.")
        "authDisabled"->t("Bu giriş yöntemi sunucuda kapalı.","This sign-in method is disabled on the server.")
        "expired"->t("Kodun süresi doldu","Code expired")
        "rate"->t("Çok fazla deneme yapıldı. Bir süre sonra tekrar dene.","Too many attempts. Please try again later.")
        "storage"->t("Cihazın güvenli depolama alanına erişilemedi. Boş alanı kontrol et.","Could not access secure storage. Check available space.")
        "snapshot"->t("Cihazdaki listeler okunamadı. Eşitleme bekliyor.","Could not read device playlists. Sync is pending.")
        "security"->t("Cihazda güvenli oturum başlatılamadı.","Could not start a secure session on this device.")
        "timeout"->t("Sunucu zamanında cevap vermedi. Tekrar dene.","The server took too long to respond. Try again.")
        "network"->if(state.signed)t("Eşitleme sunucusuna ulaşılamadı. Oturumun açık.","Sync server unavailable. You are signed in.") else t("Giriş sunucusuna ulaşılamadı. Tekrar dene.","Sign-in service unavailable. Try again.")
        "authService"->t("Giriş hizmeti işlemi tamamlayamadı. Tekrar dene.","The sign-in service could not complete this request.")
        "expiredSession"->t("Oturum süresi doldu. Yerel kayıtlarını koruyarak tekrar giriş yap.","Session expired. Protect your local changes before signing in again.")
        "access"->t("Sunucu erişim izni vermedi. Hesap doğrulamasını kontrol et.","Access denied. Check your account verification.")
        "invalidData"->t("Hesaptaki kayıt açılamadı. Cihazdaki listeler korundu.","Could not open cloud data. Device playlists kept.")
        "cloud","failed","syncFailed"->t("Eşitleme tamamlanamadı. Şimdi eşitle ile tekrar dene.","Sync incomplete. Select Sync now to try again.")
        else->""
    }
    AlertDialog(onDismissRequest={close()},properties=DialogProperties(securePolicy=androidx.compose.ui.window.SecureFlagPolicy.SecureOn),
        title={Text(t("FreeIPTV hesabı","FreeIPTV account"))},
        text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(state.busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(state.signed && state.initializing && state.note !in setOf("signed","pending","waitingForLists")) {
                Text(t("Giriş yapıldı","Signed in"),color=Color(0xFF7FE4AE))
            }
            if(note.isNotEmpty())Text(note,color=Color(0xFFF5C76B))
            if(state.note=="match"){
                Text(t("Bağlantı kodu","Link code"))
                Text(state.matchCode,style=MaterialTheme.typography.headlineMedium)
                Text(t("iPhone’da onaydan sonra görünen bağlantı koduyla karşılaştır. Yalnızca iki kod aynıysa devam et. Kod görünmüyorsa FreeIPTV’yi güncelle.","Compare this with the link code on your iPhone after approval. Continue only if both match. If no code appears, update FreeIPTV."))
                if(state.localCount>0)Text(t("Bu cihazdaki ${state.localCount} liste ve IPTV girişleri, profiller, favoriler, geçmiş ve ortak ayarlar hesaba eşitlenecek.","The ${state.localCount} playlists on this device, IPTV logins, profiles, favorites, history and shared settings will sync with this account."))
                Button(onClick={account.confirmPair(state.matchCode)}){Text(t("Kodlar aynı, eşitle","Codes match, sync"))}
            }else if(state.qr.isNotEmpty()){
                val bmp=remember(state.qr){PhoneAddServer.generateQrBitmap(state.qr)}
                if(bmp!=null)Image(bmp.asImageBitmap(),"QR",Modifier.size(212.dp))
                Text(state.qr.substringAfter('#').take(6).uppercase()+" · 5 min")
                Text(t("Bu kodu paylaşma. Eşleştirme bitene kadar bu ekranı açık tut.","Keep this code private and leave this screen open until pairing finishes."))
            }else if(!state.signed){
                Button(onClick={pass="";reveal=false;account.startQR()},enabled=!state.busy){Text(t("iPhone ile eşleştir","Pair with iPhone"))}
                Text(t("Diğer telefonunda FreeIPTV hesabın açıksa QR ile eşleştir. Yedek parolası gerekmez. İstersen e-postanla da giriş yapabilirsin.","Pair by QR if you’re signed in on another phone. No backup password needed. You can also sign in by email."))
                OutlinedTextField(mail,{mail=it},label={Text(t("FreeIPTV e-posta adresi","FreeIPTV email"))},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Email,autoCorrectEnabled=false))
                OutlinedTextField(pass,{pass=it},label={Text(t("Parola · en az 10 karakter","Password · 10+ characters"))},
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false),
                    visualTransformation=if(reveal)VisualTransformation.None else PasswordVisualTransformation(),singleLine=true)
                if(pass.isNotEmpty()){
                    TextButton(onClick={reveal=!reveal}){Text(if(reveal)t("Parolayı gizle","Hide password") else t("Parolayı göster","Show password"))}
                    if(pass!=pass.trim())Text(t("Parolanın başında veya sonunda boşluk var.","Your password has a leading or trailing space."))
                }
                val ok=!state.busy && mail.contains("@") && pass.length>=10
                Button(onClick={account.login(mail,pass,false);pass="";reveal=false},enabled=ok){Text(t("Giriş yap","Sign in"))}
                OutlinedButton(onClick={account.login(mail,pass,true);pass="";reveal=false},enabled=ok){Text(t("Hesap oluştur","Create account"))}
                TextButton(onClick={account.login(mail,pass,false,true);pass="";reveal=false},enabled=ok){Text(t("Doğrulama e-postasını tekrar gönder","Resend verification"))}
            }else{
                Text(if(state.paired)t("Bağlı cihaz","Linked device") else state.mail)
                Text(t("Bu cihazda ${state.localCount} liste","${state.localCount} playlists on this device"))
                Text(t("Bulut yedeği","Cloud backup"),fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                if(state.cloudVerifiedAt>0L)Text(t("Son doğrulanan kopya: ","Last verified copy: ")+
                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(state.cloudVerifiedAt)))
                else Text(t("Henüz bu cihazda doğrulanmış yedek yok.","No backup verified on this device yet."))
                if(state.cloudBoxBytes>0L)Text(t("Şifreli kopya: ","Encrypted copy: ")+
                    android.text.format.Formatter.formatFileSize(androidx.compose.ui.platform.LocalContext.current,state.cloudBoxBytes))
                Text(t("Teknik sınır: Bir şifreli yedek en fazla 10 MiB. Video dosyaları dahil değil.","Technical limit: 10 MiB per encrypted backup. Video files excluded."))
                Text(t("IPTV girişleri, canlı kanallar, favoriler ve izleme konumları yedeklenir. Film ve dizi katalogları sunucudan yeniden alınır.","IPTV logins, live channels, favorites and progress are saved. Movie and series catalogs reload from their providers."))
                if(selection=="restore"){
                    Text(t("Bulut kopyası bu cihazdaki listeleri ve geçmişi değiştirecek. Önce güvenli yerel kurtarma kopyası alınacak.","Cloud data replaces local playlists and history. A protected recovery copy will be saved first."))
                    Button(onClick={account.restoreCloud();selection=""},enabled=!state.busy){Text(t("Buluttan geri yüklemeyi onayla","Confirm cloud restore"))}
                    TextButton(onClick={selection=""}){Text(t("İptal","Cancel"))}
                }
                if(selection=="undo"){
                    Text(t("Bulut geri yüklenmeden önceki cihaz kopyası geri gelecek. Buluta otomatik gönderilmeyecek.","The copy from before cloud restore will return to this device. It will not upload automatically."))
                    Button(onClick={account.undoCloudRestore();selection=""},enabled=!state.busy){Text(t("Önceki kopyayı geri al","Recover previous copy"))}
                    TextButton(onClick={selection=""}){Text(t("İptal","Cancel"))}
                }
                if(state.recoveryPaused){
                    Text(t("Eşitleme duraklatıldı. Devam edersen bu cihazdaki kopya buluta gönderilebilir.","Sync is paused. Resuming may upload this device’s copy."))
                    if(selection=="resumeRecovery"){
                        Button(onClick={account.sync(resumeRecovery=true);selection=""},enabled=!state.busy){Text(t("Eşitlemeyi onayla","Confirm sync"))}
                        TextButton(onClick={selection=""}){Text(t("Cihazda tut","Keep on device"))}
                    }else if(selection.isEmpty())Button(onClick={selection="resumeRecovery"},enabled=!state.busy){Text(t("Eşitlemeye devam et","Resume sync"))}
                }else if(state.conflict){
                    state.cloudCount?.let{Text(t("Bulutta $it liste","$it playlists in the cloud"))}
                    if(selection.isEmpty()){
                        if(state.localCount>0)Button(onClick={selection="local"},enabled=!state.busy){Text(t("Bu cihazdaki listeleri gönder","Send playlists from this device"))}
                        OutlinedButton(onClick={selection="cloud"},enabled=!state.busy){Text(t("Buluttaki kopyayı kullan","Use cloud version"))}
                    }else if(selection=="local" || selection=="cloud"){
                        Text(if(selection=="local")t("Buluttaki listeler bu cihazdaki kopyayla değiştirilecek.","This device’s copy will replace the playlists in the cloud.") else t("Bulut kopyası bu cihazdaki listelerin yerini alacak.","The cloud copy will replace the playlists on this device."))
                        Button(onClick={account.sync(selection);selection=""},enabled=!state.busy){Text(t("Değişikliği onayla","Confirm replacement"))}
                        TextButton(onClick={selection=""}){Text(t("Geri","Back"))}
                    }
                }else if(state.note=="playing"){
                    Button(onClick={com.freeiptv.players.service.SharedPlayerHolder.stopPlayback();account.sync()},enabled=!state.busy){
                        Text(t("Oynatmayı durdur ve eşitle","Stop playback and sync"))
                    }
                }else if(selection.isEmpty()){
                    Button(onClick={account.sync(backupNow=true)},enabled=!state.busy){Text(t("Şimdi yedekle","Back up now"))}
                    TextButton(onClick={account.sync()},enabled=!state.busy){Text(t("Şimdi eşitle","Sync now"))}
                    OutlinedButton(onClick={selection="restore"},enabled=!state.busy && !state.initializing){Text(t("Buluttan geri yükle","Restore from cloud"))}
                }
                if(state.recoveryAt>0 && !state.initializing && selection.isEmpty()){
                    Text(t("Yerel kurtarma kopyası: ","Local recovery copy: ")+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(state.recoveryAt)))
                    OutlinedButton(onClick={selection="undo"},enabled=!state.busy){Text(t("Önceki cihaz kopyasını geri al","Recover previous local copy"))}
                }
                if(!state.paired){
                    if(state.matchCode.isNotEmpty() && pending.isEmpty()){
                        Text(t("Bağlantı kodu","Link code"))
                        Text(state.matchCode,style=MaterialTheme.typography.headlineMedium)
                        Text(t("Eşleştirdiğin cihazda aynı kodu görüyorsan oradan onayla.","Confirm on the linked device only if it shows this code."))
                    }
                    if(pending.isNotEmpty()){
                        Text(t("Yalnızca kendi cihazındaki kodla aynıysa onayla. Bu cihaz tüm listelerine erişecek.","Confirm only if the code matches your device. It will access all playlists."))
                        Text(pending.substringAfter('#').take(6).uppercase())
                        OutlinedTextField(device,{device=it},label={Text(t("Cihaz adı","Device name"))})
                        Button(onClick={account.approve(device)},enabled=!state.busy){Text(t("Cihaza izin ver","Approve device"))}
                    }
                    TextButton(onClick={account.listDevices()},enabled=!state.busy){Text(t("QR ile bağlanan cihazlar","QR-linked devices"))}
                    for((id,label) in state.devices)OutlinedButton(onClick={account.revoke(id)},enabled=!state.busy){Text(label+" · "+t("Erişimi kaldır","Revoke"))}
                }
                if(confirm && state.initializing)Text(t("Oturum kapanır. Cihazdaki listelerin korunur.","Sign out and keep playlists on this device."))
                else if(confirm)Text(t("Hesap kapanır ve misafir kayıtların geri gelir. Önce eşitle.","Your guest data will return. Sync first."))
                OutlinedButton(onClick={if(confirm)account.signOut() else confirm=true},enabled=!state.busy){Text(if(confirm)t("Çıkışı onayla","Confirm sign out") else t("Çıkış yap","Sign out"))}
            }
        }},
        confirmButton={TextButton(onClick={close()}){Text(when{
            state.signed->t("Kapat","Close")
            state.note=="match" || state.qr.isNotEmpty() || state.note=="pairing"->t("Eşleştirmeyi iptal et","Cancel pairing")
            else->t("Misafir olarak devam et","Continue as guest")
        })}})
}
