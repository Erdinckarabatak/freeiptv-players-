import XCTest

final class Navigation: XCTestCase {
    let app=XCUIApplication()
    override func setUpWithError() throws {
        continueAfterFailure=false
    }
    func start(_ mode:String) {
        app.launchArguments=[mode,"-autoHide","NO"]
        app.launch()
    }
    func playing(_ name:String) {
        let target=app.buttons["rail-"+name]
        XCTAssertTrue(target.waitForExistence(timeout:6))
        XCTAssertEqual(target.value as? String,"Oynatılıyor")
    }
    #if os(iOS)
    func testSportVisibility(){
        start("-showHome")
        app.buttons["tab-3"].tap()
        let c=app.buttons["play-Arena Spor 2"]
        XCTAssertTrue(c.waitForExistence(timeout:8))
        for i in 0...1 {
            app.buttons["edit-stations"].tap()
            let row=app.buttons["visibility-Arena Spor 2"]
            XCTAssertTrue(row.waitForExistence(timeout:6))
            row.tap()
            app.buttons["save-visibility"].tap()
            XCTAssertTrue(app.buttons["edit-stations"].waitForExistence(timeout:6))
            if i==0 {XCTAssertFalse(c.exists)} else {XCTAssertTrue(c.waitForExistence(timeout:6))}
        }
    }
    func testGuestProfileRename(){
        start("-showHome")
        app.buttons["tab-1"].tap()
        let group=app.buttons["group-Yerel"]
        XCTAssertTrue(group.waitForExistence(timeout:8));group.tap()
        let star=app.buttons["favorite-Kent TV"]
        XCTAssertTrue(star.waitForExistence(timeout:8))
        if star.value as? String != "Eklendi"{star.tap()}
        app.buttons["profile-name"].tap()
        let direct=app.buttons["profile-rename-direct"]
        XCTAssertTrue(direct.waitForExistence(timeout:8));direct.tap()
        let field=app.textFields["new-name"]
        XCTAssertTrue(field.waitForExistence(timeout:8));field.tap()
        let old=field.value as? String ?? ""
        field.typeText(String(repeating:XCUIKeyboardKey.delete.rawValue,count:old.count)+"QA Profile")
        app.buttons["save-name"].tap()
        XCTAssertTrue(app.staticTexts["profile-name-saved"].waitForExistence(timeout:5))
        XCTAssertEqual(field.value as? String,"QA Profile")
        app.buttons["profile-edit-close"].tap()
        let name=app.buttons["profile-name"]
        XCTAssertTrue(name.waitForExistence(timeout:5))
        XCTAssertEqual(name.label,"QA Profile")
        app.buttons["tab-6"].tap()
        XCTAssertTrue(app.buttons["play-Kent TV"].waitForExistence(timeout:8))
    }
    func testFavoriteWithoutOpening(){
        start("-showHome")
        app.buttons["tab-1"].tap()
        let group=app.buttons["group-Yerel"]
        XCTAssertTrue(group.waitForExistence(timeout:8));group.tap()
        let star=app.buttons["favorite-Kent TV"]
        XCTAssertTrue(star.waitForExistence(timeout:8))
        if star.value as? String=="Eklendi" {star.tap()}
        star.tap()
        XCTAssertEqual(star.value as? String,"Eklendi")
        XCTAssertFalse(app.buttons["live-expand"].exists)
        XCTAssertFalse(app.buttons["watch-options"].exists)
        app.buttons["tab-6"].tap()
        XCTAssertTrue(app.buttons["play-Kent TV"].waitForExistence(timeout:8))
        let mark=app.buttons["favorite-Kent TV"]
        XCTAssertTrue(mark.exists)
        mark.tap()
        XCTAssertFalse(app.buttons["play-Kent TV"].waitForExistence(timeout:2))
    }
    func testFavoriteOrder(){
        start("-showHome")
        app.buttons["tab-1"].tap()
        let group=app.buttons["group-Yerel"]
        XCTAssertTrue(group.waitForExistence(timeout:8));group.tap()
        for name in ["Kent TV","Sahil TV"]{
            let star=app.buttons["favorite-"+name]
            XCTAssertTrue(star.waitForExistence(timeout:8))
            if star.value as? String != "Eklendi"{star.tap()}
        }
        app.buttons["tab-6"].tap()
        let order=app.buttons["favorite-order"]
        XCTAssertTrue(order.waitForExistence(timeout:8));order.tap()
        let down=app.buttons["favorite-order-down-Kent TV"]
        XCTAssertTrue(down.waitForExistence(timeout:8))
        down.tap()
        app.buttons["favorite-order-save"].tap()
        let a=app.buttons["play-Kent TV"],b=app.buttons["play-Sahil TV"]
        XCTAssertTrue(a.waitForExistence(timeout:8));XCTAssertTrue(b.exists)
        let predicate=NSPredicate{_,_ in b.frame.minY<a.frame.minY}
        expectation(for:predicate,evaluatedWith:nil);waitForExpectations(timeout:8)
    }
    func testLiveDeck(){
        start("-showHome")
        app.buttons["tab-1"].tap()
        let group=app.buttons["group-Yerel"]
        XCTAssertTrue(group.waitForExistence(timeout:8));group.tap()
        let station=app.buttons["play-Kent TV"]
        XCTAssertTrue(station.waitForExistence(timeout:8));station.tap()
        let close=app.buttons["live-close"]
        XCTAssertTrue(close.waitForExistence(timeout:8));close.tap()
        XCTAssertTrue(station.waitForExistence(timeout:6))
        station.tap()
        XCTAssertTrue(app.buttons["live-expand"].waitForExistence(timeout:6))
        station.tap()
        XCTAssertTrue(app.buttons["watch-options"].waitForExistence(timeout:8))
    }
    func testSameNavigation(){
        start("-showHome")
        let names=["Ana Sayfa","Canlı TV","Rehber","Spor","Filmler","Diziler","Favori"]
        for (i,name) in names.enumerated(){
            let button=app.buttons["tab-"+String(i)]
            XCTAssertTrue(button.waitForExistence(timeout:6))
            XCTAssertTrue(button.isHittable)
            XCTAssertEqual(button.label,name)
            button.tap()
            XCTAssertTrue(button.isSelected)
        }
        app.buttons["tab-1"].tap()
        XCTAssertTrue(app.buttons["group-Yerel"].waitForExistence(timeout:6))
        app.buttons["group-Yerel"].tap()
        XCTAssertTrue(app.buttons["play-Kent TV"].waitForExistence(timeout:6))
        app.buttons["global-mute"].tap()
        app.buttons["tab-0"].tap()
        XCTAssertTrue(app.buttons["tab-0"].isSelected)
    }
    func qrStart(){
        app.launchArguments=["-showHome","-SyncLab"]
        app.launch()
        XCTAssertTrue(app.buttons["add-list"].waitForExistence(timeout:6))
        app.buttons["add-list"].tap()
        XCTAssertTrue(app.buttons["add-qr"].waitForExistence(timeout:6))
    }
    func assertCloudQR(){
        XCTAssertTrue(app.staticTexts["qr-account"].waitForExistence(timeout:5))
        let code=app.staticTexts["qr-compare"]
        XCTAssertTrue(code.waitForExistence(timeout:12))
        XCTAssertEqual(code.label.count,6)
        XCTAssertTrue(app.descendants(matching:.any)["qr-symbol"].exists)
        XCTAssertFalse(app.buttons["Hesap oluştur"].exists)
        XCTAssertFalse(app.textFields["account-mail"].exists)
        XCTAssertFalse(app.buttons["Kodu yenile"].exists)
        XCTAssertFalse(app.buttons["add-provider"].exists)
        XCTAssertTrue(app.buttons["qr-use-email"].exists)
    }
    func testQrMenu(){
        qrStart()
        XCTAssertTrue(app.buttons["add-provider"].exists)
        app.buttons["add-qr"].tap()
        assertCloudQR()
        app.buttons["qr-use-email"].tap()
        XCTAssertTrue(app.textFields["account-mail"].waitForExistence(timeout:6))
        XCTAssertTrue(app.buttons["account-login"].exists)
        XCTAssertFalse(app.buttons["Hesap oluştur"].exists)
        let back=app.buttons["qr-return"]
        XCTAssertTrue(back.waitForExistence(timeout:4))
        back.tap()
        assertCloudQR()
    }
    func testQrLinkWithLab() throws {
        guard ProcessInfo.processInfo.environment["PAIR_QA"]=="1" || Bundle(for:Navigation.self).url(forResource:"pair-lab",withExtension:"txt") != nil else {throw XCTSkip("Requires isolated pairing lab")}
        qrStart()
        app.buttons["add-qr"].tap()
        assertCloudQR()
        print("QA QR ready to scan")
        XCTAssertTrue(app.buttons["Deneme"].waitForExistence(timeout:38))
        XCTAssertTrue(app.buttons["Deneme 2"].exists)
        XCTAssertFalse(app.buttons["qr-use-email"].exists)
        XCTAssertFalse(app.buttons["Hesap oluştur"].exists)
        print("PASS iPhone received both sample profiles")
    }
    func testQrSavedCredentials() throws {
        guard Bundle(for:Navigation.self).url(forResource:"pair-lab",withExtension:"txt") != nil else {throw XCTSkip("Requires a completed local pairing")}
        app.launchArguments=["-verifyVault","-SyncLab"]
        app.launch()
        XCTAssertTrue(app.staticTexts["VAULT PASS"].waitForExistence(timeout:13))
        print("PASS local iPhone vault after QR, username, password, PIN, 2200 items, favorites and history")
    }
    func testQrBackup(){
        qrStart()
        app.buttons["Kapat"].tap()
        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["settings-backup"].waitForExistence(timeout:5))
        app.buttons["settings-backup"].tap()
        XCTAssertTrue(app.buttons["backup-receive"].waitForExistence(timeout:5))
        XCTAssertFalse(app.buttons["add-provider"].exists)
        XCTAssertFalse(app.buttons["qr-use-email"].exists)
    }
    func testOpenAndroidFile(){
        app.launchArguments=["-backupTransferFixture","-directFileFixture"]
        app.launch()
        let field=app.secureTextFields["import-pass"]
        XCTAssertTrue(field.waitForExistence(timeout:15))
        let confirm=app.buttons["import-confirm"]
        XCTAssertFalse(confirm.isEnabled)
        field.tap();field.typeText("demo72")
        XCTAssertTrue(confirm.isEnabled)
        confirm.tap()
        let receipt=app.staticTexts["import-result"]
        XCTAssertTrue(receipt.waitForExistence(timeout:25))
        XCTAssertTrue(receipt.label.contains("Aktarım tamamlandı"))
        XCTAssertTrue(app.buttons["Deneme"].exists)
        app.terminate()
        start("-verifyTransferSafety")
        XCTAssertTrue(app.staticTexts["TRANSFER SAFETY PASS"].waitForExistence(timeout:15))
    }
    func testEncryptedBackupTransfer(){
        app.launchArguments=["-backupTransferFixture"]
        app.launch()
        let entry=app.buttons["backup-receive"]
        XCTAssertTrue(entry.waitForExistence(timeout:20))
        entry.tap()
        XCTAssertTrue(app.staticTexts["backup-received"].waitForExistence(timeout:5))
        let field=app.secureTextFields["backup-transfer-password"]
        XCTAssertTrue(field.exists)
        XCTAssertTrue(field.isHittable)
        let shot=XCTAttachment(screenshot:app.screenshot());shot.name="Backup password visible";shot.lifetime = .keepAlways;add(shot)
        let confirm=app.buttons["backup-restore-confirm"]
        XCTAssertFalse(confirm.isEnabled)
        field.tap();field.typeText("wrong")
        XCTAssertTrue(confirm.isEnabled)
        confirm.tap()
        XCTAssertTrue(app.staticTexts["backup-transfer-error"].waitForExistence(timeout:15))
        XCTAssertTrue(field.isHittable)
        field.tap();field.typeText("demo72")
        confirm.tap()
        XCTAssertTrue(app.alerts.firstMatch.waitForExistence(timeout:25))
        XCTAssertTrue(app.alerts.firstMatch.staticTexts.containing(NSPredicate(format:"label CONTAINS %@", "başarıyla geri yüklendi")).firstMatch.exists)
        app.alerts.firstMatch.buttons["OK"].tap()
        app.terminate()
        start("-verifyTransferSafety")
        XCTAssertTrue(app.staticTexts["TRANSFER SAFETY PASS"].waitForExistence(timeout:15))
    }
    func testQrSettings(){
        qrStart()
        app.buttons["Kapat"].tap()
        app.buttons["settings"].tap()
        XCTAssertTrue(app.buttons["settings-qr"].waitForExistence(timeout:6))
        app.buttons["settings-qr"].tap()
        assertCloudQR()
    }
    func testQrHome(){
        qrStart()
        app.buttons["Kapat"].tap()
        XCTAssertTrue(app.buttons["qr-entry"].waitForExistence(timeout:6))
        app.buttons["qr-entry"].tap()
        assertCloudQR()
    }
    #endif
    func testBrowseAndSelect() throws {
        start("-showPlayer")
        playing("Arena Spor")
        XCTAssertFalse(app.buttons["rail-Kent TV"].exists)
        let next=app.buttons["rail-Arena Spor 2"]
        #if os(tvOS)
        let remote=XCUIRemote.shared
        XCTAssertTrue(app.buttons["rail-Arena Spor"].hasFocus)
        remote.press(.right)
        XCTAssertTrue(next.hasFocus)
        playing("Arena Spor")
        remote.press(.select)
        #else
        let rail=app.scrollViews["channel-strip"]
        let start=rail.coordinate(withNormalizedOffset:CGVector(dx:0.8,dy:0.5))
        start.press(forDuration:0.08,thenDragTo:rail.coordinate(withNormalizedOffset:CGVector(dx:0.22,dy:0.5)))
        XCTAssertTrue(app.staticTexts["playing-title"].label=="Arena Spor")
        rail.swipeRight()
        next.tap()
        #endif
        playing("Arena Spor 2")
        #if os(tvOS)
        remote.press(.menu)
        #else
        app.buttons["Listeye dön"].tap()
        #endif
        XCTAssertTrue(app.buttons["play-Arena Spor 2"].waitForExistence(timeout:6))
    }
    func testLocal() {
        #if os(tvOS)
        start("-localPlayer")
        #else
        start("-showDemo")
        let local=app.buttons["group-Yerel"]
        XCTAssertTrue(local.waitForExistence(timeout:5))
        if !local.isHittable {app.scrollViews["categories"].swipeLeft()}
        local.tap()
        app.buttons["play-Kent TV"].tap()
        #endif
        playing("Kent TV")
        XCTAssertFalse(app.buttons["rail-Arena Spor"].exists)
        #if os(tvOS)
        XCUIRemote.shared.press(.right)
        XCUIRemote.shared.press(.select)
        #else
        app.buttons["rail-Sahil TV"].tap()
        #endif
        playing("Sahil TV")
    }
    func testFilePlayback() {
        app.launchEnvironment["IPTV_LOCAL_CLIP"]=Self.clip
        start("-testVideo")
        XCTAssertTrue(app.staticTexts["video-advanced-Test 1"].waitForExistence(timeout:10))
        playing("Test 1")
        #if os(tvOS)
        XCUIRemote.shared.press(.right)
        playing("Test 1")
        XCUIRemote.shared.press(.select)
        #else
        app.buttons["rail-Test 2"].tap()
        #endif
        XCTAssertTrue(app.staticTexts["video-advanced-Test 2"].waitForExistence(timeout:10))
        playing("Test 2")
    }
    #if os(iOS)
    func testLiveSwipeDoesNotSwitch(){
        start("-showPlayer")
        func assertPlaying(){
            let rail=app.buttons["rail-Arena Spor"]
            if !rail.exists{app.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.46)).tap()}
            playing("Arena Spor")
        }
        assertPlaying()
        let center=app.coordinate(withNormalizedOffset:CGVector(dx:0.77,dy:0.45))
        center.press(forDuration:0.08,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.23,dy:0.45)))
        assertPlaying()
        app.coordinate(withNormalizedOffset:CGVector(dx:0.23,dy:0.45)).press(forDuration:0.08,thenDragTo:center)
        assertPlaying()
    }
    func testSeriesAutoNext(){
        app.launchEnvironment["IPTV_LOCAL_CLIP"]=Self.episodeClip
        start("-testSeriesAutoplay")
        for name in ["QA S1 B1","QA S1 B2","QA S2 B1"]{
            XCTAssertTrue(app.staticTexts["video-advanced-"+name].waitForExistence(timeout:16),name)
        }
        let tab=app.buttons["tab-5"]
        expectation(for:NSPredicate{_,_ in tab.exists && tab.isHittable},evaluatedWith:nil)
        waitForExpectations(timeout:20)
    }
    func testSeriesAutoNextOff(){
        app.launchEnvironment["IPTV_LOCAL_CLIP"]=Self.episodeClip
        start("-testSeriesAutoplayOff")
        XCTAssertTrue(app.staticTexts["video-advanced-QA S1 B1"].waitForExistence(timeout:12))
        let tab=app.buttons["tab-5"]
        expectation(for:NSPredicate{_,_ in tab.exists && tab.isHittable},evaluatedWith:nil)
        waitForExpectations(timeout:20)
        XCTAssertFalse(app.staticTexts["video-advanced-QA S1 B2"].exists)
    }
    func testLandscapeNavigation(){
        XCUIDevice.shared.orientation = .landscapeLeft
        defer{XCUIDevice.shared.orientation = .portrait}
        start("-showHome")
        let live=app.buttons["tab-1"]
        XCTAssertTrue(live.waitForExistence(timeout:9));XCTAssertTrue(live.isHittable)
        live.tap()
        let local=app.buttons["group-Yerel"]
        XCTAssertTrue(local.waitForExistence(timeout:8));local.tap()
        let station=app.buttons["play-Kent TV"]
        XCTAssertTrue(station.waitForExistence(timeout:8));XCTAssertTrue(station.isHittable)
        station.tap()
        let expand=app.buttons["live-expand"]
        XCTAssertTrue(expand.waitForExistence(timeout:8));expand.tap()
        playing("Kent TV")
    }
    func testBackgroundAudio(){
        start("-testTracks")
        let clock=app.staticTexts["video-advanced-Test MKV"]
        XCTAssertTrue(clock.waitForExistence(timeout:12))
        let before=Int(clock.label.components(separatedBy:" ").last ?? "") ?? -1
        XCTAssertGreaterThanOrEqual(before,0)
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval:6)
        app.activate()
        XCTAssertTrue(clock.waitForExistence(timeout:8))
        let after=Int(clock.label.components(separatedBy:" ").last ?? "") ?? -1
        XCTAssertGreaterThanOrEqual(after,before+4)
    }
    #endif
    func testTracks() {
        start("-testTracks")
        let t=app.staticTexts["tracks-status"]
        XCTAssertTrue(t.waitForExistence(timeout:18))
        XCTAssertTrue(t.label.contains("Tracks 10/20"),t.label)
        XCTAssertTrue(app.staticTexts["video-advanced-Test MKV"].waitForExistence(timeout:10))
        #if os(iOS)
        app.buttons["watch-options"].tap()
        app.buttons["voices"].tap()
        app.buttons["audio-3"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["captions"].tap()
        app.buttons["sub-2"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["Kapat"].tap()
        XCTAssertTrue(t.waitForExistence(timeout:5))
        XCTAssertTrue(t.label.contains("3/2"),t.label)
        #endif
    }
    func testCloudRecovery() throws {
        guard let path=Bundle(for:Navigation.self).url(forResource:"lab-user",withExtension:"txt") else{throw XCTSkip("Local Firebase emulators not enabled")}
        let mail=try String(contentsOf:path,encoding:.utf8).trimmingCharacters(in:.whitespacesAndNewlines)
        guard mail.hasPrefix("qa92-") else{throw XCTSkip("Recovery fixture not configured")}
        app.launchEnvironment["FIPTV_LAB_MAIL"]=mail
        app.launchArguments=["-SyncLab","-cloud-recovery-qa"]
        app.launch()
        let done=app.staticTexts["RECOVERY IOS PASS"]
        let failed=app.staticTexts.matching(NSPredicate(format:"label BEGINSWITH %@", "RECOVERY FAIL")).firstMatch
        let end=app.staticTexts.matching(NSPredicate(format:"label BEGINSWITH %@", "RECOVERY")).firstMatch
        XCTAssertTrue(end.waitForExistence(timeout:90))
        XCTAssertTrue(done.exists,failed.exists ? failed.label:"Recovery result missing")
    }
    func testCloud() throws {
        guard let path=Bundle(for:Navigation.self).url(forResource:"lab-user",withExtension:"txt") else{throw XCTSkip("Local Firebase emulators not enabled")}
        app.launchEnvironment["FIPTV_LAB_MAIL"]=try String(contentsOf:path,encoding:.utf8).trimmingCharacters(in:.whitespacesAndNewlines)
        app.launchArguments=["-SyncLab","-check-cloud"]
        app.launch()
        let loaded=app.buttons["Deneme"].waitForExistence(timeout:18)
        let loggedOut=app.staticTexts["CLOUD PASS"].waitForExistence(timeout:15)
        let error=app.staticTexts.matching(NSPredicate(format:"label BEGINSWITH %@", "CLOUD ERROR")).firstMatch
        let details=error.exists ? error.label:"Status not displayed"
        XCTAssertTrue(loaded,details)
        XCTAssertTrue(loggedOut,details)
        XCTAssertFalse(app.buttons["Deneme"].exists)
    }
    func testVault() {
        start("-restoreSample")
        XCTAssertTrue(app.buttons["Deneme"].waitForExistence(timeout:12))
        app.terminate()
        start("-verifyVault")
        XCTAssertTrue(app.staticTexts["VAULT PASS"].waitForExistence(timeout:12))
    }
    func testMovie() {
        start("-movies")
        #if os(iOS)
        let c=app.buttons["play-Gökyüzünün Rengi"]
        XCTAssertTrue(c.waitForExistence(timeout:6))
        c.tap()
        #endif
        let watch=app.buttons["watch-now"]
        XCTAssertTrue(watch.waitForExistence(timeout:7))
        #if os(iOS)
        watch.tap()
        #else
        XCTAssertTrue(watch.hasFocus)
        XCUIRemote.shared.press(.select)
        #endif
        XCTAssertTrue(app.staticTexts["playing-title"].waitForExistence(timeout:5))
    }
    func testSeries() {
        start("-series")
        #if os(iOS)
        let c=app.buttons["play-Kıyı"]
        XCTAssertTrue(c.waitForExistence(timeout:6))
        c.tap()
        #endif
        XCTAssertTrue(app.buttons["season-2"].waitForExistence(timeout:7))
        #if os(iOS)
        app.buttons["season-2"].tap()
        app.buttons["episode-1"].tap()
        #else
        XCUIRemote.shared.press(.select)
        #endif
        XCTAssertTrue(app.staticTexts["playing-title"].waitForExistence(timeout:6))
    }
    private static let episodeClip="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"
    private static let clip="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"
}
