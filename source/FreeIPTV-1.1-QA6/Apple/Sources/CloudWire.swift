import Foundation
import CryptoKit

enum SyncError:Error {
    case offline, unconfigured, login, verify, conflict, invalid, expired, tooLarge, revoked, used, retryLater, expiredSession, service, storage, access, libraryChanged
    var tr:String{
        switch self {
        case .libraryChanged:return "Liste değişti. Güncel kayıtlarla tekrar denenecek."
        case .offline:return "Bağlantı kurulamadı. Kayıtlar cihazda korundu."
        case .unconfigured:return "Hesap hizmeti henüz etkinleştirilmedi."
        case .login:return "Giriş yapılamadı. E-posta ve parolayı kontrol et."
        case .verify:return "E-postandaki bağlantıyı onayla, ardından giriş yap."
        case .conflict:return "İki cihazda da değişiklik var. Kayıtların üzerine yazılmadı."
        case .invalid:return "Kayıt açılamadı. Yerel kopya korunuyor."
        case .expired:return "Eşleştirme kodunun süresi dolmuş."
        case .tooLarge:return "Listeler görseller çıkarıldığında da sınırı aşıyor. Kayıtlar bu cihazda korundu."
        case .retryLater:return "Çok sayıda deneme yapıldı. Biraz sonra tekrar dene."
        case .expiredSession:return "Oturum süresi doldu. Çıkış yapıp tekrar giriş yap."
        case .service:return "Hesap hizmetine ulaşılamadı. Lütfen tekrar dene."
        case .storage:return "Kayıtlar kaydedilemedi. Cihaz depolamasını kontrol et."
        case .access:return "Hesap hizmetine erişilemiyor. Lütfen tekrar dene."
        case .revoked:return "Bu cihazın erişimi sonlandırıldı."
        case .used:return "Bu e-posta daha önce kullanılmış. Giriş yapmayı dene."
        }
    }
}
extension SyncError {
    var en: String {
        switch self {
        case .libraryChanged: return "The library changed. Sync will retry with the latest data."
        case .offline: return "Check your connection. Your data is safe on this device."
        case .unconfigured: return "Account service is not configured."
        case .login: return "Check your email and password."
        case .verify: return "Verify your email, then sign in."
        case .conflict: return "Both devices have data. Choose which copy to use."
        case .invalid: return "Could not read the library. The local copy is safe."
        case .expired: return "The pairing code expired."
        case .tooLarge: return "The library exceeds the size limit even without artwork. All items remain on this device."
        case .revoked: return "Access to this account was revoked."
        case .used: return "Email already registered. Try signing in."
        case .retryLater: return "Too many attempts. Please try again later."
        case .expiredSession: return "Session expired. Sign out and sign in again."
        case .service: return "Account service is unavailable. Please try again."
        case .storage: return "Could not save the library. Check device storage."
        case .access: return "Account access failed. Please try again."
        }
    }
}
struct CloudConfig:Sendable {
    var apiKey:String
    var database:String
    var emulator:Bool=false
    static var current:Self {
        #if DEBUG && (targetEnvironment(simulator) || os(macOS))
        if CommandLine.arguments.contains("-SyncLab"){return .init(apiKey:"demo-key",database:"http://127.0.0.1:19000",emulator:true)}
        #endif
        return .init(apiKey:Bundle.main.object(forInfoDictionaryKey:"FreeIPTVAPIKey") as? String ?? "",database:Bundle.main.object(forInfoDictionaryKey:"FreeIPTVDatabase") as? String ?? "")
    }
    var ready:Bool{!apiKey.isEmpty && (emulator || (database.hasPrefix("https://") && (database.hasSuffix(".firebasedatabase.app") || database.hasSuffix(".firebaseio.com"))))}
}
struct Login:Codable,Sendable {
    var uid:String
    var owner:String
    var refresh:String
    var mail:String
    var key:Data
    var rev:String=""
    var etag:String="null_etag"
    // Optional for sessions saved before the first-sync checkpoint was added.
    var initial:Bool?
    var parked:Bool?
    var compact:Bool?
    var paired:Bool{uid != owner}
}
struct CloudData {
    var bytes:Data?
    var rev:String
    var etag:String
}
final class NoRedirect:NSObject,URLSessionTaskDelegate,@unchecked Sendable {
    func urlSession(_ session:URLSession,task:URLSessionTask,willPerformHTTPRedirection response:HTTPURLResponse,newRequest request:URLRequest,completionHandler:@escaping @Sendable (URLRequest?)->Void){completionHandler(nil)}
}
enum CloudCipher {
    static func derive(_ mail:String,_ password:String)throws->(String,Data){
        let password=password.precomposedStringWithCanonicalMapping
        let master=try Secret.derive(password,salt:Data(("FreeIPTV/1/"+mail).utf8),iterations:600000)
        func branch(_ label:String)->Data{Data(HMAC<SHA256>.authenticationCode(for:Data(label.utf8),using:master))}
        return (branch("firebase-login").base64EncodedString(),branch("device-vault"))
    }
    static func seal(_ data:Data,_ key:Data,_ context:String)throws->String {
        guard key.count==32 else{throw SyncError.invalid}
        let b=try AES.GCM.seal(data,using:SymmetricKey(data:key),authenticating:Data(context.utf8))
        guard let bytes=b.combined else{throw SyncError.invalid}
        let text=bytes.base64EncodedString()
        guard text.utf8.count<=10485760 else{throw SyncError.tooLarge}
        return text
    }
    static func open(_ text:String,_ key:Data,_ context:String)throws->Data{
        guard key.count==32,text.utf8.count<=10485760,let data=Data(base64Encoded:text) else{throw SyncError.invalid}
        do{return try AES.GCM.open(.init(combined:data),using:SymmetricKey(data:key),authenticating:Data(context.utf8))}
        catch{throw SyncError.invalid}
    }
}
actor CloudWire {
    let config:CloudConfig
    let client:URLSession
    private var idToken=""
    private var expiry=Date.distantPast
    private(set) var session:Login?
    init(_ config:CloudConfig = .current,session:Login?=nil){
        self.config=config;self.session=session
        let cfg=URLSessionConfiguration.ephemeral
        cfg.httpShouldSetCookies=false;cfg.urlCache=nil;cfg.timeoutIntervalForRequest=35;cfg.timeoutIntervalForResource=100
        client=URLSession(configuration:cfg,delegate:NoRedirect(),delegateQueue:nil)
    }
    deinit{client.invalidateAndCancel()}
    private func request(_ base:String,_ q:[String:String],_ method:String,_ data:Data?,_ tag:String?=nil,form:Bool=false)async throws->(Any,String){
        guard config.ready,var u=URLComponents(string:base) else{throw SyncError.unconfigured}
        u.queryItems=q.map{URLQueryItem(name:$0.key,value:$0.value)}
        u.percentEncodedQuery=u.percentEncodedQuery?.replacingOccurrences(of:"+",with:"%2B")
        guard let url=u.url else{throw SyncError.unconfigured}
        var r=URLRequest(url:url);r.httpMethod=method;r.httpBody=data
        r.setValue(form ? "application/x-www-form-urlencoded":"application/json",forHTTPHeaderField:"Content-Type")
        if let tag{r.setValue("true",forHTTPHeaderField:"X-Firebase-ETag");if !tag.isEmpty{r.setValue(tag,forHTTPHeaderField:"if-match")}}
        let bytes:Data, response:URLResponse
        do { (bytes,response)=try await client.data(for:r) }
        catch let e as URLError where e.code != .cancelled {throw SyncError.offline}
        guard let res=response as? HTTPURLResponse,bytes.count<12*1024*1024 else{throw SyncError.invalid}
        #if DEBUG
        if config.emulator {print(method,url.lastPathComponent.hasSuffix(".json") ? "data":url.lastPathComponent,res.statusCode)}
        #endif
        if res.statusCode==412 {throw SyncError.conflict}
        let database=base.hasPrefix(config.database+"/")
        if res.statusCode==429 {throw SyncError.retryLater}
        if res.statusCode==413 {throw SyncError.tooLarge}
        if res.statusCode==401 || res.statusCode==403 {
            guard database else {throw SyncError.access}
            throw SyncError.revoked
        }
        if res.statusCode==400{
            guard !database else{throw SyncError.service}
            let detail=String(decoding:bytes,as:UTF8.self)
            if detail.contains("EMAIL_EXISTS"){throw SyncError.used}
            if detail.contains("TOO_MANY_ATTEMPTS"){throw SyncError.retryLater}
            if detail.contains("INVALID_REFRESH_TOKEN") || detail.contains("TOKEN_EXPIRED"){throw SyncError.expiredSession}
            if detail.contains("USER_DISABLED"){throw SyncError.access}
            if ["INVALID_LOGIN_CREDENTIALS","INVALID_PASSWORD","EMAIL_NOT_FOUND","INVALID_EMAIL"].contains(where:{detail.contains($0)}){throw SyncError.login}
            throw SyncError.service
        }
        guard (200...299).contains(res.statusCode) else{throw SyncError.offline}
        let obj:Any=bytes.isEmpty ? NSNull():try JSONSerialization.jsonObject(with:bytes,options:.fragmentsAllowed)
        return (obj,res.value(forHTTPHeaderField:"ETag") ?? "")
    }
    private func auth(_ action:String,_ body:Object)async throws->Object {
        #if DEBUG && (targetEnvironment(simulator) || os(macOS))
        let host=config.emulator ? "http://127.0.0.1:19099/identitytoolkit.googleapis.com":"https://identitytoolkit.googleapis.com"
        #else
        let host="https://identitytoolkit.googleapis.com"
        #endif
        let result=try await request(host+"/v1/accounts:"+action,["key":config.apiKey],"POST",JSONSerialization.data(withJSONObject:body))
        guard let obj=result.0 as? Object else{throw SyncError.login}
        return obj
    }
    func login(_ email:String,_ password:String,signUp:Bool)async throws{
        let address=email.trimmingCharacters(in:.whitespacesAndNewlines).lowercased()
        guard address.contains("@"),password.utf16.count>=10 else{throw SyncError.login}
        let (proof,key)=try CloudCipher.derive(address,password)
        let r=try await auth(signUp ? "signUp":"signInWithPassword",["email":address,"password":proof,"returnSecureToken":true])
        let token=r.str("idToken"),uid=r.str("localId")
        guard !token.isEmpty,!uid.isEmpty,!r.str("refreshToken").isEmpty else{throw SyncError.login}
        let details=try await auth("lookup",["idToken":token])
        guard let user=(details["users"] as? [Object])?.first,user.str("localId")==uid,user.str("email").lowercased()==address else{throw SyncError.login}
        guard user["emailVerified"] as? Bool==true else{
            if signUp {_=try await auth("sendOobCode",["requestType":"VERIFY_EMAIL","idToken":token])}
            throw SyncError.verify
        }
        session=Login(uid:uid,owner:uid,refresh:r.str("refreshToken"),mail:address,key:key)
        idToken=token;expiry=Date().addingTimeInterval(3000)
    }
    func resend(_ email:String,_ password:String)async throws{
        let address=email.trimmingCharacters(in:.whitespacesAndNewlines).lowercased()
        let proof=try CloudCipher.derive(address,password).0
        let r=try await auth("signInWithPassword",["email":address,"password":proof,"returnSecureToken":true])
        _=try await auth("sendOobCode",["requestType":"VERIFY_EMAIL","idToken":r.str("idToken")])
    }
    private func token()async throws->String {
        if expiry>Date(),!idToken.isEmpty{return idToken}
        guard let saved=session else{throw SyncError.login}
        #if DEBUG && (targetEnvironment(simulator) || os(macOS))
        let host=config.emulator ? "http://127.0.0.1:19099/securetoken.googleapis.com":"https://securetoken.googleapis.com"
        #else
        let host="https://securetoken.googleapis.com"
        #endif
        let form="grant_type=refresh_token&refresh_token="+(saved.refresh.addingPercentEncoding(withAllowedCharacters:.alphanumerics) ?? "")
        let (raw,_)=try await request(host+"/v1/token",["key":config.apiKey],"POST",Data(form.utf8),form:true)
        guard let r=raw as? Object,r.str("user_id")==saved.uid,!r.str("id_token").isEmpty else{throw SyncError.login}
        if !r.str("refresh_token").isEmpty {session?.refresh=r.str("refresh_token")}
        idToken=r.str("id_token");expiry=Date().addingTimeInterval(3000)
        return idToken
    }
    private func db(_ path:String,_ method:String="GET",_ value:Any?=nil,tag:String?=nil)async throws->(Any,String){
        var q=["auth":try await token()]
        if config.emulator {q["ns"]="demo-freeiptv-default-rtdb"}
        let data=try value.map{try JSONSerialization.data(withJSONObject:$0,options:.fragmentsAllowed)}
        return try await request(config.database+"/"+path+".json",q,method,data,tag)
    }
    func revision()async throws->String {
        guard let l=session else{throw SyncError.login}
        return try await db("vaults/"+l.owner+"/id").0 as? String ?? ""
    }
    func fetch()async throws->CloudData{
        guard let l=session else{throw SyncError.login}
        let (raw,etag)=try await db("vaults/"+l.owner,tag:"")
        if raw is NSNull {return CloudData(bytes:nil,rev:"",etag:etag.isEmpty ? "null_etag" : etag)}
        guard !etag.isEmpty else{throw SyncError.invalid}
        guard let obj=raw as? Object,obj.str("v")=="1",let id=UUID(uuidString:obj.str("id")) else{throw SyncError.invalid}
        let bytes=try CloudCipher.open(obj.str("box"),l.key,"freeiptv/1/"+l.owner+"/"+id.uuidString.lowercased())
        return CloudData(bytes:bytes,rev:id.uuidString.lowercased(),etag:etag)
    }
    // Update the in-memory checkpoint only once its persisted copy is available.
    func checkpoint(_ value:Login){
        guard session?.uid==value.uid,session?.owner==value.owner else{return}
        session=value
    }
    func accept(_ data:CloudData){session?.rev=data.rev;session?.etag=data.etag}
    func push(_ bytes:Data,matching:String?=nil)async throws{
        guard let l=session,!l.etag.isEmpty else{throw SyncError.login}
        let rev=UUID().uuidString.lowercased()
        let box=try CloudCipher.seal(bytes,l.key,"freeiptv/1/"+l.owner+"/"+rev)
        let value:Object=["id":rev,"v":1,"box":box]
        let expected=matching ?? l.etag
        guard !expected.isEmpty else{throw SyncError.invalid}
        let (_,tag)=try await db("vaults/"+l.owner,"PUT",value,tag:expected)
        if !tag.isEmpty {session?.etag=tag;session?.rev=rev}
        else {let saved=try await fetch();guard saved.rev==rev else{throw SyncError.conflict};accept(saved)}
    }
    func pairStart()async throws->String{
        let r=try await auth("signUp",["returnSecureToken":true])
        let uid=r.str("localId"),nonce=UUID().uuidString.lowercased(),key=try Secret.random(32)
        guard !uid.isEmpty else{throw SyncError.login}
        session=Login(uid:uid,owner:"",refresh:r.str("refreshToken"),mail:"",key:key)
        idToken=r.str("idToken");expiry=Date().addingTimeInterval(3000)
        do{
            _=try await db("pair/"+nonce,"PUT",["device":uid,"expires":Int64((Date().timeIntervalSince1970+300)*1000)] as Object)
        }catch{
            let anonymousToken=idToken
            Task{_ = try? await self.auth("delete",["idToken":anonymousToken])}
            throw error
        }
        return "freeiptv://pair#"+nonce+"."+uid+"."+key.map{String(format:"%02x",$0)}.joined()
    }
    // Only for the short-lived, unlinked receiver created by pairStart.
    func discardReceiver(_ link:String)async {
        guard let l=session,l.owner.isEmpty,l.mail.isEmpty,let (nonce,id,_)=Self.pairParts(link),id==l.uid else{return}
        _=try? await db("pair/"+nonce,"DELETE")
        _=try? await auth("delete",["idToken":idToken])
        session=nil;idToken=""
    }
    func approve(_ url:String,label:String)async throws{
        guard let l=session,!l.paired,let parts=Self.pairParts(url) else{throw SyncError.invalid}
        let (code,device,key)=parts
        let path="pair/"+code
        let (raw,tag)=try await db(path,tag:"")
        guard let p=raw as? Object,p.str("device")==device,p["box"]==nil,!tag.isEmpty else{throw SyncError.expired}
        let box=try CloudCipher.seal(l.key,key,"pair/"+code+"/"+device+"/"+l.owner)
        var updated=p;updated["box"]=box;updated["owner"]=l.owner
        _=try await db(path,"PUT",updated,tag:tag)
        _=try await db("links/"+l.owner+"/"+device,"PUT",["active":true,"label":String(label.prefix(50))] as Object)
    }
    nonisolated static func pairParts(_ url:String)->(String,String,Data)?{
        guard url.hasPrefix("freeiptv://pair#") else{return nil}
        let p=url.dropFirst("freeiptv://pair#".count).components(separatedBy:".")
        guard p.count==3,UUID(uuidString:p[0]) != nil,p[1].range(of:"^[A-Za-z0-9_-]{10,128}$",options:.regularExpression) != nil,p[2].count==64 else{return nil}
        let b=Array(p[2].utf8);var key=Data()
        for i in stride(from:0,to:64,by:2){guard let n=UInt8(String(decoding:b[i...i+1],as:UTF8.self),radix:16) else{return nil};key.append(n)}
        return(p[0],p[1],key)
    }
    func finishPair(_ link:String)async throws->Bool{
        guard let l=session,let (code,device,key)=Self.pairParts(link),l.uid==device else{throw SyncError.invalid}
        let path="pair/"+code
        guard let p=try await db(path).0 as? Object,let box=p["box"] as? String else{return false}
        let owner=p.str("owner")
        let vault=try CloudCipher.open(box,key,"pair/"+code+"/"+device+"/"+owner)
        guard vault.count==32 else{throw SyncError.invalid}
        guard let access=try await db("links/"+owner+"/"+device).0 as? Object,access["active"] as? Bool==true else{return false}
        session?.owner=owner;session?.key=vault
        _=try? await db(path,"DELETE")
        return true
    }
    func devices()async throws->[String:String]{
        guard let l=session,!l.paired else{return [:]}
        let raw=try await db("links/"+l.owner).0 as? Object ?? [:]
        return raw.mapValues{($0 as? Object)?.str("label") ?? ""}
    }
    func revoke(_ uid:String)async throws{
        guard let l=session,!uid.isEmpty,(uid==l.uid || !l.paired),uid.range(of:"^[A-Za-z0-9_-]+$",options:.regularExpression) != nil else{throw SyncError.invalid}
        _=try await db("links/"+l.owner+"/"+uid,"DELETE")
    }
}
