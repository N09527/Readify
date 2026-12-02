; Readify Windows x64 Installer Script (Inno Setup 6)
#ifndef MyAppVersion
  #define MyAppVersion "1.4.0.1"
#endif
#ifndef SourceAppDir
  #define SourceAppDir "..\build\compose\binaries\main\app\Readify"
#endif
#ifndef OutputDirPath
  #define OutputDirPath "..\..\dist"
#endif
#ifndef OutputExeBaseName
  #define OutputExeBaseName "Readify-v1.4.0.1-windows-x64-setup"
#endif

[Setup]
AppId={{8F49D561-9A2E-4F84-B193-4E20D1400001}
AppName=Readify
AppVersion={#MyAppVersion}
AppVerName=Readify v{#MyAppVersion}
AppPublisher=Readify
AppSupportURL=https://github.com/N09527/Readify
DefaultDirName={autopf}\Readify
DefaultGroupName=Readify
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
DisableProgramGroupPage=yes
OutputDir={#OutputDirPath}
OutputBaseFilename={#OutputExeBaseName}
SetupIconFile=..\src\main\resources\icon.ico
UninstallDisplayIcon={app}\Readify.exe
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"
#if FileExists(AddBackslash(CompilerPath) + "Languages\ChineseTraditional.isl")
Name: "chinesetraditional"; MessagesFile: "compiler:Languages\ChineseTraditional.isl"
#endif

[Tasks]
Name: "desktopicon"; Description: "建立桌面捷徑 (&D)"; GroupDescription: "附加捷徑："; Flags: checkedonce

[Files]
Source: "{#SourceAppDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\Readify"; Filename: "{app}\Readify.exe"
Name: "{autodesktop}\Readify"; Filename: "{app}\Readify.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\Readify.exe"; Description: "立即啟動 Readify 電子書與漫畫閱讀器"; Flags: nowait postinstall skipifsilent
