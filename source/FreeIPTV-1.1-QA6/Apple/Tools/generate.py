from pathlib import Path
import hashlib,plistlib,json,subprocess,os
root=Path(__file__).resolve().parents[1]
os.chdir(root)
BUNDLE='com.erdinckarabatak.freeiptvplayers'
TEAM='48646DG599'
info=dict(CFBundleDisplayName="FreeIPTV",CFBundleIdentifier="$(PRODUCT_BUNDLE_IDENTIFIER)",CFBundleExecutable="$(EXECUTABLE_NAME)",CFBundleName="$(PRODUCT_NAME)",CFBundleInfoDictionaryVersion="6.0",CFBundleDevelopmentRegion="tr",CFBundlePackageType="APPL",CFBundleShortVersionString="$(MARKETING_VERSION)",CFBundleVersion="$(CURRENT_PROJECT_VERSION)",NSAppTransportSecurity=dict(NSAllowsArbitraryLoads=True),NSLocalNetworkUsageDescription="Kendi ağınızdaki oynatma listeleri ve yayınlara bağlanmak için kullanılır.",ITSAppUsesNonExemptEncryption=False)
info["FreeIPTVAPIKey"]=os.getenv("FREEIPTV_API_KEY","")
info["FreeIPTVDatabase"]=os.getenv("FREEIPTV_DATABASE","")
info["CFBundleURLTypes"]=[dict(CFBundleURLName=BUNDLE+".pair",CFBundleURLSchemes=["freeiptv"])]
info["UIAppFonts"]=[f.name for f in sorted(Path("Fonts").glob("*.ttf"))]
info['UIBackgroundModes']=['audio']
for tv in (False,True):
 d=info.copy()
 if not tv:
  backupID=BUNDLE+'.backup'
  d['UTExportedTypeDeclarations']=[dict(UTTypeIdentifier=backupID,UTTypeDescription='FreeIPTV Backup',UTTypeConformsTo=['public.data'],UTTypeTagSpecification={'public.filename-extension':['fiptv']})]
  d['CFBundleDocumentTypes']=[dict(CFBundleTypeName='FreeIPTV Backup',CFBundleTypeRole='Viewer',LSHandlerRank='Owner',LSItemContentTypes=[backupID])]
  d['LSSupportsOpeningDocumentsInPlace']=True
  orientations=["UIInterfaceOrientationPortrait","UIInterfaceOrientationLandscapeLeft","UIInterfaceOrientationLandscapeRight"]
  d.update(UILaunchScreen={},UISupportedInterfaceOrientations=orientations,UIApplicationSceneManifest=dict(UIApplicationSupportsMultipleScenes=False),UIRequiresFullScreen=False)
  d['UISupportedInterfaceOrientations~ipad']=orientations+["UIInterfaceOrientationPortraitUpsideDown"]
 with open('TV.plist' if tv else 'Mobile.plist','wb') as f: plistlib.dump(d,f)
with open('Internal.plist','wb') as f:plistlib.dump(dict(method='app-store-connect',destination='upload',testFlightInternalTestingOnly=True,manageAppVersionAndBuildNumber=False,teamID=TEAM,signingStyle='automatic',uploadSymbols=True),f)
with open('PrivacyInfo.xcprivacy','wb') as f:plistlib.dump(dict(NSPrivacyTracking=False,NSPrivacyCollectedDataTypes=[dict(NSPrivacyCollectedDataType="NSPrivacyCollectedDataType"+kind,NSPrivacyCollectedDataTypeLinked=True,NSPrivacyCollectedDataTypeTracking=False,NSPrivacyCollectedDataTypePurposes=['NSPrivacyCollectedDataTypePurposeAppFunctionality']) for kind in ('EmailAddress','UserID','OtherUserContent')],NSPrivacyAccessedAPITypes=[dict(NSPrivacyAccessedAPIType='NSPrivacyAccessedAPICategoryUserDefaults',NSPrivacyAccessedAPITypeReasons=['CA92.1'])]),f)
def cat(folder,**items):
 folder.mkdir(parents=True,exist_ok=True)
 (folder/'Contents.json').write_text(json.dumps(dict(info=dict(version=1,author='xcode'),**items),indent=2))
assets=Path('Assets')
mobile=assets/'Mobile.xcassets'
tvcat=assets/'TV.xcassets'
for p in [mobile,tvcat]:cat(p)
cat(mobile/'AppIcon.appiconset',images=[dict(filename='Icon.png',platform='ios',idiom='universal',size='1024x1024')])
brand=tvcat/'App Icon & Top Shelf Image.brandassets'
stacks=[('App Icon','primary-app-icon','400x240'),('App Icon - App Store','primary-app-icon','1280x768')]
shelves=[('Top Shelf Image','top-shelf-image','1920x720'),('Top Shelf Image Wide','top-shelf-image-wide','2320x720')]
cat(brand,assets=[dict(idiom='tv',size=sz,role=r,filename=n+('.imagestack' if r=='primary-app-icon' else '.imageset')) for n,r,sz in stacks+shelves])
render=[]
def renderfile(path,w,h,typ):
 if not path.exists():render.append([str(path),str(w),str(h),typ])
renderfile(mobile/'AppIcon.appiconset/Icon.png',1024,1024,'iphone')
for n,_,sz in stacks+shelves:
 w,h=map(int,sz.split('x'))
 folder=brand/(n+('.imagestack' if w<=1280 else '.imageset'))
 def img(p,kind):
  scales=[1] if w==1280 else [1,2]
  cat(p,images=[dict(idiom='tv',filename=f'Art{s}.png',scale=f'{s}x') for s in scales])
  for s in scales:renderfile(p/f'Art{s}.png',w*s,h*s,kind)
 if w>1280:img(folder,'shelf')
 else:
  cat(folder,layers=[dict(filename=k+'.imagestacklayer') for k in ['Play','Ring','Base']])
  for k in ['Play','Ring','Base']:
   layer=folder/(k+'.imagestacklayer')
   cat(layer)
   img(layer/'Content.imageset',k)
if render:
 subprocess.run(['swift','Tools/Icons.swift'],input=json.dumps(render),text=True,check=True)
project=Path('FreeIPTV.xcodeproj')
project.mkdir(exist_ok=True)
objs={}
def uid(k):return hashlib.sha1(k.encode()).hexdigest().upper()[:24]
def add(k,isa,**o):
 objs[uid(k)]=dict(isa=isa,**o);return uid(k)
def conf(k,settings):
 ids=[]
 for mode in ['Debug','Release']:
  st=settings.copy()
  st.update(SWIFT_OPTIMIZATION_LEVEL='-Onone' if mode=='Debug' else '-O',SWIFT_ACTIVE_COMPILATION_CONDITIONS='DEBUG' if mode=='Debug' else '',DEBUG_INFORMATION_FORMAT='dwarf' if mode=='Debug' else 'dwarf-with-dsym',ENABLE_TESTABILITY='YES' if mode=='Debug' else 'NO')
  ids.append(add(k+mode,'XCBuildConfiguration',name=mode,buildSettings=st))
 return add(k+'config','XCConfigurationList',buildConfigurations=ids,defaultConfigurationIsVisible=0,defaultConfigurationName='Release')
refs={}
def ref(p,typ):
 s=str(p)
 if s not in refs:refs[s]=add(s,'PBXFileReference',lastKnownFileType=typ,path=s,sourceTree='<group>')
 return refs[s]
src=[ref(p,'sourcecode.swift') for p in sorted(Path('Sources').glob('*.swift'))]
media=[ref(p,'file') for p in sorted(Path('Media').glob('*.mp4'))]+[ref(Path('PrivacyInfo.xcprivacy'),'text.xml')]
media.extend(ref(f,"file") for f in sorted(Path("Fonts").glob("*.ttf")))
if os.environ.get("SIMULATOR_FIXTURES")=="1":
 media.extend(ref(Path("Tests")/f,"file") for f in ("testtrack.mkv","fixture.fiptv"))
targets=[]; products=[]
for tv in [False,True]:
 name='FreeIPTVTV' if tv else 'FreeIPTV'
 settings=dict(SDKROOT='appletvos' if tv else 'iphoneos',TARGETED_DEVICE_FAMILY='3' if tv else '1,2',PRODUCT_BUNDLE_IDENTIFIER=BUNDLE,PRODUCT_NAME=name,SWIFT_VERSION='5.0',DEVELOPMENT_TEAM=TEAM,CODE_SIGN_STYLE='Automatic',MARKETING_VERSION='1.1',CURRENT_PROJECT_VERSION='6' if tv else '14',ONLY_ACTIVE_ARCH='YES',INFOPLIST_FILE='TV.plist' if tv else 'Mobile.plist',ASSETCATALOG_COMPILER_APPICON_NAME='App Icon & Top Shelf Image' if tv else 'AppIcon',SUPPORTS_MACCATALYST='NO',LD_RUNPATH_SEARCH_PATHS=['$(inherited)','@executable_path/Frameworks'],SUPPORTED_PLATFORMS='appletvos appletvsimulator' if tv else 'iphoneos iphonesimulator',ENABLE_USER_SCRIPT_SANDBOXING='YES',GENERATE_INFOPLIST_FILE='NO')
 settings['TVOS_DEPLOYMENT_TARGET' if tv else 'IPHONEOS_DEPLOYMENT_TARGET']='17.0'
 lib='TVVLCKit' if tv else 'MobileVLCKit'
 path=Path('Vendor')/lib/(lib+'-binary')
 if not (path/(lib+'.xcframework')).exists():subprocess.run(['python3','Tools/frameworks.py'],check=True)
 framework=ref(path/(lib+'.xcframework'),'wrapper.xcframework')
 licenses=[ref(path/'COPYING.txt','text')]
 phases=[]
 for kind,inputs in [('Sources',src),('Frameworks',[framework]),('Resources',media+licenses+[ref(tvcat if tv else mobile,'folder.assetcatalog')])]:
  files=[add(name+f,'PBXBuildFile',fileRef=f) for f in inputs]
  phases.append(add(name+kind,'PBX'+kind+'BuildPhase',buildActionMask=2147483647,files=files,runOnlyForDeploymentPostprocessing=0))
 embed=add(name+'embedfile','PBXBuildFile',fileRef=framework,settings=dict(ATTRIBUTES=['CodeSignOnCopy','RemoveHeadersOnCopy']))
 phases.append(add(name+'embed','PBXCopyFilesBuildPhase',buildActionMask=2147483647,dstPath='',dstSubfolderSpec=10,files=[embed],name='Embed Frameworks',runOnlyForDeploymentPostprocessing=0))
 product=add(name+'.app','PBXFileReference',explicitFileType='wrapper.application',path=name+'.app',sourceTree='BUILT_PRODUCTS_DIR')
 products.append(product)
 target=add(name,'PBXNativeTarget',buildConfigurationList=conf(name,settings),buildPhases=phases,buildRules=[],dependencies=[],name=name,productName=name,productReference=product,productType='com.apple.product-type.application')
 targets.append(target)
 tn=name+'UITests'
 testcfg={k:v for k,v in settings.items() if k not in ['ASSETCATALOG_COMPILER_APPICON_NAME','INFOPLIST_FILE']}
 testcfg.update(TEST_TARGET_NAME=name,GENERATE_INFOPLIST_FILE='YES',PRODUCT_NAME=tn,PRODUCT_BUNDLE_IDENTIFIER=BUNDLE+'.uitests')
 testProd=add(tn+'.xctest','PBXFileReference',explicitFileType='wrapper.cfbundle',path=tn+'.xctest',sourceTree='BUILT_PRODUCTS_DIR')
 products.append(testProd)
 proxy=add(tn+'proxy','PBXContainerItemProxy',containerPortal=uid('project'),proxyType=1,remoteGlobalIDString=target,remoteInfo=name)
 dep=add(tn+'dep','PBXTargetDependency',target=target,targetProxy=proxy)
 tphases=[]
 for kind,inputs in [('Sources',[ref('Tests/Navigation.swift','sourcecode.swift')]),('Frameworks',[]),('Resources',[ref('Tests/lab-user.txt','text')] if os.environ.get('SYNC_LAB')=='1' else ([ref('Tests/pair-lab.txt','text')] if os.environ.get('PAIR_QA')=='1' else []))]:
  files=[add(tn+f,'PBXBuildFile',fileRef=f) for f in inputs]
  tphases.append(add(tn+kind,'PBX'+kind+'BuildPhase',buildActionMask=2147483647,files=files,runOnlyForDeploymentPostprocessing=0))
 test=add(tn,'PBXNativeTarget',buildConfigurationList=conf(tn,testcfg),buildPhases=tphases,buildRules=[],dependencies=[dep],name=tn,productName=tn,productReference=testProd,productType='com.apple.product-type.bundle.ui-testing')
 targets.append(test)
 testref=f'<BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{test}" BuildableName="{tn}.xctest" BlueprintName="{tn}" ReferencedContainer="container:FreeIPTV.xcodeproj"/>'
 scheme=project/'xcshareddata/xcschemes';scheme.mkdir(parents=True,exist_ok=True)
 b=f'<BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{target}" BuildableName="{name}.app" BlueprintName="{name}" ReferencedContainer="container:FreeIPTV.xcodeproj"/>'
 (scheme/(name+'.xcscheme')).write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
<BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries><BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES">{b}</BuildActionEntry></BuildActionEntries></BuildAction>
<TestAction buildConfiguration="Debug"><Testables><TestableReference skipped="NO">{testref}</TestableReference></Testables></TestAction>
<LaunchAction buildConfiguration="Debug" launchStyle="0"><BuildableProductRunnable runnableDebuggingMode="0">{b}</BuildableProductRunnable></LaunchAction>
<ProfileAction buildConfiguration="Release"/><AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/></Scheme>''')
prod=add('prods','PBXGroup',children=products,name='Products',sourceTree='<group>')
main=add('root','PBXGroup',children=list(refs.values())+[prod],sourceTree='<group>')
pr=add('project','PBXProject',attributes=dict(LastUpgradeCheck='1600'),buildConfigurationList=conf('all',dict(CLANG_ENABLE_MODULES='YES',CLANG_ENABLE_OBJC_ARC='YES')),compatibilityVersion='Xcode 14.0',developmentRegion='tr',knownRegions=['tr','en','Base'],mainGroup=main,productRefGroup=prod,projectDirPath='',projectRoot='',targets=targets)
def fmt(x):
 if isinstance(x,dict):return '{\n'+''.join(str(k)+' = '+fmt(v)+';\n' for k,v in x.items())+'}'
 if isinstance(x,list):return '('+','.join(map(fmt,x))+')'
 if type(x)==int:return str(x)
 return json.dumps(x)
(project/'project.pbxproj').write_text('// !$*UTF8*$!\n'+fmt(dict(archiveVersion=1,classes={},objectVersion=56,objects=objs,rootObject=pr))+'\n')
print('Generated',len(src),'Swift files,',len(media),'resources')
