#define MyAppName "MicaReel"
#define MyAppVersion "1.0.0"
#define MyAppPublisher "MicaReel"
#define MyAppExeName "MicaReel.exe"
#define SourceDir "..\desktopApp\build\compose\binaries\main\app\MicaReel"

[Setup]
AppId={{8F3C6A2E-4B71-4E9C-9D1A-5C2B7E8A1042}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={localappdata}\{#MyAppName}
DefaultGroupName={#MyAppName}
PrivilegesRequired=lowest
DisableWelcomePage=yes
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableReadyPage=yes
DisableFinishedPage=yes
AllowNoIcons=yes
OutputDir=..\desktopApp\build\compose\binaries\main
OutputBaseFilename=MicaReel-Setup-{#MyAppVersion}
SetupIconFile=..\desktopApp\src\desktop-icons\icon-windows.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "..\desktopApp\build\mpv-runtime\*"; DestDir: "{app}\mpv"; Flags: ignoreversion recursesubdirs createallsubdirs skipifsourcedoesntexist

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"

[Registry]
Root: HKCU; Subkey: "Software\Classes\cloudstreamrepo"; ValueType: string; ValueName: ""; ValueData: "URL:MicaReel Extension Repository Link"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\cloudstreamrepo"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKCU; Subkey: "Software\Classes\cloudstreamrepo\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: "{app}\{#MyAppExeName},0"
Root: HKCU; Subkey: "Software\Classes\cloudstreamrepo\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#MyAppExeName}"" ""%1"""
Root: HKCU; Subkey: "Software\Classes\.cs3"; ValueType: string; ValueName: ""; ValueData: "MicaReel.cs3"; Flags: uninsdeletevalue
Root: HKCU; Subkey: "Software\Classes\MicaReel.cs3"; ValueType: string; ValueName: ""; ValueData: "MicaReel Extension File"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\MicaReel.cs3\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: "{app}\{#MyAppExeName},0"
Root: HKCU; Subkey: "Software\Classes\MicaReel.cs3\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#MyAppExeName}"" ""%1"""

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "Launch {#MyAppName}"; Flags: nowait postinstall

[Code]
function PostMessage(hWnd: HWND; Msg: UINT; wParam, lParam: Longint): BOOL;
  external 'PostMessageW@user32.dll stdcall';

procedure CurPageChanged(CurPageID: Integer);
begin
  if CurPageID = wpReady then
  begin
    PostMessage(WizardForm.NextButton.Handle, $00F5, 0, 0);
  end;
end;
