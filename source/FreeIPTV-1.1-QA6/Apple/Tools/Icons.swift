import AppKit
let rows = try! JSONDecoder().decode([[String]].self, from: FileHandle.standardInput.readDataToEndOfFile())
let bg = NSColor(srgbRed: 11/255, green: 13/255, blue: 21/255, alpha: 1)
let gold = NSColor(srgbRed: 1, green: 0.82, blue: 0.42, alpha: 1)
for a in rows {
    let w=Int(a[1])!, h=Int(a[2])!, kind=a[3], shelf=kind=="shelf"
    let opaque = shelf || kind=="Base" || kind=="iphone"
    let canvas=CGContext(data:nil,width:w,height:h,bitsPerComponent:8,bytesPerRow:0, space:CGColorSpaceCreateDeviceRGB(),bitmapInfo: (opaque ? CGImageAlphaInfo.noneSkipLast : CGImageAlphaInfo.premultipliedLast).rawValue)!
    let ctx=NSGraphicsContext(cgContext:canvas,flipped:false)
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current=ctx
    let W=CGFloat(w),H=CGFloat(h)
    let rect=NSRect(x:0,y:0,width:W,height:H)
    if opaque { bg.setFill(); rect.fill() }
    if shelf {
        NSGradient(starting:NSColor(srgbRed:0.09,green:0.15,blue:0.28,alpha:1),ending:bg)!.draw(in:rect,angle:20)
        let label = NSAttributedString(string:"FreeIPTV",attributes:[.font:NSFont.systemFont(ofSize:H*0.22,weight:.bold),.foregroundColor:NSColor.white])
        label.draw(at:NSPoint(x:W*0.5-H*0.24,y:(H-label.size().height)/2))
    }
    let cg = ctx.cgContext
    cg.translateBy(x:W*0.5-(shelf ? H*0.55 : 0), y:H*0.5)
    let scale=H/512*(shelf ? 0.53 : (kind=="iphone" ? 1 : 1.02))
    cg.scaleBy(x:scale,y:-scale)
    if kind=="iphone" || shelf || kind=="Ring" {
        let circle=NSBezierPath(ovalIn:NSRect(x:-169,y:-151,width:320,height:320))
        circle.appendOval(in:NSRect(x:-137,y:-119,width:256,height:256))
        circle.windingRule = .evenOdd
        NSGraphicsContext.saveGraphicsState()
        circle.addClip()
        NSGradient(starting:NSColor(srgbRed:0.29,green:0.55,blue:1,alpha:1),ending:NSColor(srgbRed:0.77,green:0.46,blue:0.92,alpha:1))!.draw(in:circle.bounds,angle:45)
        NSGraphicsContext.restoreGraphicsState()
    }
    if kind=="iphone" || shelf || kind=="Play" {
        let play=NSBezierPath()
        play.move(to:.init(x:-48,y:-56));play.line(to:.init(x:62,y:8));play.line(to:.init(x:-48,y:72));play.close()
        NSColor.white.setFill();play.fill()
        let star=NSBezierPath()
        star.move(to:.init(x:128,y:-180))
        star.curve(to:.init(x:188,y:-120),controlPoint1:.init(x:136,y:-143),controlPoint2:.init(x:153,y:-128))
        star.curve(to:.init(x:128,y:-60),controlPoint1:.init(x:153,y:-112),controlPoint2:.init(x:136,y:-95))
        star.curve(to:.init(x:68,y:-120),controlPoint1:.init(x:120,y:-95),controlPoint2:.init(x:103,y:-112))
        star.curve(to:.init(x:128,y:-180),controlPoint1:.init(x:103,y:-128),controlPoint2:.init(x:120,y:-143))
        gold.setFill();star.fill()
    }
    NSGraphicsContext.restoreGraphicsState()
    let url=URL(fileURLWithPath:a[0])
    let out=CGImageDestinationCreateWithURL(url as CFURL,"public.png" as CFString,1,nil)!
    CGImageDestinationAddImage(out,canvas.makeImage()!,nil)
    precondition(CGImageDestinationFinalize(out))
}
