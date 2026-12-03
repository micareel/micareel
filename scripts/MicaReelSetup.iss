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
Compression=lzma2/normal
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"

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
