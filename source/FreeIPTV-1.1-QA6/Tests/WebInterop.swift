import Foundation
@main struct WebInterop{
 static func main() async throws {
    precondition(CloudConfig.current.emulator)
    let mail=try String(contentsOf:URL(fileURLWithPath:"Tests/lab-web-mail.txt"),encoding:.utf8)
    let w=CloudWire();try await w.login(mail,"QA.WebOnly+96!",signUp:false)
    let row=try await w.fetch();var model=try AndroidImport.restore(row.bytes!,password:"").validated()
    precondition(model.state.account?.user=="demo" && model.state.account?.password=="qa")
    precondition(model.state.current.favorites.count==1 && model.state.current.recent.values.first?.position==88)
    let key=model.state.current.recent.keys.first!
    model.state.current.recent[key]!.position=140
    await w.accept(row);try await w.push(Exchange.export(model,rebuildCatalog:true))
    print("PASS Web -> encrypted cloud -> Apple: 88 seconds, favorite & login, updated to 140")
 }
}
