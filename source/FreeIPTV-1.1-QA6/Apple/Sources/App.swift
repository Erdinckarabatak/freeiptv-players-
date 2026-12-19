import SwiftUI
import UniformTypeIdentifiers
import AVFoundation

#if os(tvOS)
let onTV=true
#else
let onTV=false
#endif

enum Ink {
    static let canvas=Color(red:0.035,green:0.048,blue:0.082)
    static let card=Color(red:0.090,green:0.117,blue:0.179)
    static let blue=Color(red:0.092,green:0.261,blue:0.504)
    static let gold=Color(red:245/255,green:199/255,blue:107/255)
    static let muted=Color(red:0.676,green:0.744,blue:0.839)
    static let outline=Color.white.opacity(0.14)
    static let accents:[Color]=[.indigo,.blue,.teal,.purple,.pink,.orange,.cyan]
    static func accent(_ channel:Channel) -> Color {
        accents[Int(channel.id.prefix(3),radix:16).map{$0 % accents.count} ?? 0]
    }
}

struct Brand: View {
    var body: some View {
        #if os(iOS)
        Text("✦ FreeIPTV").font(AndroidLook.font(17,true)).foregroundStyle(AndroidLook.gold)
        #else
        HStack(spacing:onTV ? 13:8) {
            Image(systemName:"play.circle.fill").font(.system(size:onTV ? 42:26))
                .foregroundStyle(LinearGradient(colors:[.cyan,.indigo],startPoint:.topLeading,endPoint:.bottomTrailing))
                .overlay(alignment:.topTrailing) { Image(systemName:"sparkle").font(.system(size:onTV ? 19:13)).foregroundStyle(Ink.gold).offset(x:4,y:-3) }
            Text("FreeIPTV").font(.system(size:onTV ? 36:22,weight:.bold,design:.rounded))
        }.fixedSize()
        #endif
    }
}

struct Tile: ButtonStyle {
    var active=false
    var radius:CGFloat=16
    func makeBody(configuration: Configuration) -> some View {
        TileSurface(configuration:configuration,active:active,radius:radius)
    }
    struct TileSurface:View {
        let configuration:Configuration
        let active:Bool
        let radius:CGFloat
        @Environment(\.isFocused) private var focused
        var body:some View {
            configuration.label
                .foregroundStyle(.white)
                .background(focused ? Ink.blue : (active ? Ink.blue.opacity(0.85) : Ink.card.opacity(0.96)),in:RoundedRectangle(cornerRadius:radius))
                .overlay(RoundedRectangle(cornerRadius:radius).stroke(focused ? Ink.gold : (active ? Color.cyan.opacity(0.8) : Ink.outline),lineWidth:focused ? 4 : 1))
                .scaleEffect(configuration.isPressed ? 0.96 : 1)
                .animation(.easeOut(duration:0.12),value:focused)
        }
    }
}
struct IconAction: View {
    let symbol:String
    let label:String
    var active=false
    let action:()->Void
    var body:some View {
        Button(action:action) {
            Image(systemName:symbol).font(.system(size:onTV ? 26:17,weight:.semibold))
                .foregroundStyle(active ? Ink.gold:.white)
                .frame(width:onTV ? 68:44,height:onTV ? 62:44).contentShape(Rectangle())
        }.buttonStyle(Tile(active:active,radius:onTV ? 18:14)).accessibilityLabel(label)
    }
}
struct StationLogo:View {
    let channel:Channel
    let size:CGFloat
    var body:some View {
        ZStack {
            RoundedRectangle(cornerRadius:size*0.24).fill(Color.white.opacity(0.08))
            if let logo=channel.logo {
                AsyncImage(url:logo) {phase in
                    if let im=phase.image { im.resizable().scaledToFit().padding(size*0.09).background(Color.white,in:RoundedRectangle(cornerRadius:size*0.24)) }
                    else {initials}
                }
            } else {initials}
        }.frame(width:size,height:size).clipped().accessibilityHidden(true)
    }
    private var initials:some View {
        return Image(systemName:channel.kind == .live ? "tv":channel.kind == .movie ? "film":"play.rectangle.on.rectangle").font(.system(size:size*0.39,weight:.medium)).foregroundStyle(.secondary)
    }
}

@main struct FreeIPTVPlayersAppleApp: App {
    @StateObject private var store=ChannelStore()
    var body:some Scene {
        WindowGroup {
            LibraryView().environmentObject(store).preferredColorScheme(.dark)
                .tint(Ink.gold)
        }
    }
}

