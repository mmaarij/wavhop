; ============================================================================
; Wavhop Windows Installer Script (Inno Setup 6)
; - Per-user install to %LOCALAPPDATA%\Programs\Wavhop (no UAC admin required)
; - Start Menu shortcut, optional Desktop shortcut, optional Windows Auto-Start
; - Clean Uninstall: closes running Wavhop, removes HKCU Run auto-start entry,
;   and deletes %LOCALAPPDATA%\Wavhop (DPAPI config, credentials & AES key)
; ============================================================================

#ifndef MyAppVersion
  #define MyAppVersion "1.0.0"
#endif

#ifndef PublishDir
  #define PublishDir "..\release-out"
#endif

#define MyAppName "Wavhop"
#define MyAppPublisher "Wavhop"
#define MyAppURL "https://github.com/mmaarij/wavhop"
#define MyAppExeName "Wavhop.exe"

[Setup]
AppId={{8D6E4A21-7C3F-4B9E-9F52-5C2A1E9B4D70}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}
AppUpdatesURL={#MyAppURL}/releases
DefaultDirName={localappdata}\Programs\{#MyAppName}
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\installer-out
OutputBaseFilename=Wavhop-Setup-win-x64
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
AppMutex=Global\WavhopSingleInstance
CloseApplications=force
RestartApplications=no
SetupIconFile=..\..\assets\icon.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
UninstallDisplayName={#MyAppName}

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "autostart"; Description: "Launch Wavhop automatically at Windows sign-in"; GroupDescription: "Startup:"; Flags: checkedonce

[Files]
Source: "{#PublishDir}\{#MyAppExeName}"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Registry]
; Optional auto-start entry created if user checks the Startup task during install
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Wavhop"; ValueData: """{app}\{#MyAppExeName}"" --minimized"; Tasks: autostart; Flags: uninsdeletevalue

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "Launch {#MyAppName}"; Flags: nowait postinstall skipifsilent
; Relaunch minimized when running as a silent auto-update (/VERYSILENT)
Filename: "{app}\{#MyAppExeName}"; Parameters: "--minimized"; Flags: nowait runasoriginaluser; Check: WizardSilent

[UninstallDelete]
; Cleanly remove all DPAPI-encrypted config, MQTT credentials, and AES-256-GCM keys
Type: filesandordirs; Name: "{localappdata}\Wavhop"
Type: filesandordirs; Name: "{app}"

[Code]
procedure KillRunningWavhop();
var
  ResultCode: Integer;
begin
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM Wavhop.exe', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

function InitializeSetup(): Boolean;
begin
  KillRunningWavhop();
  Result := True;
end;

function InitializeUninstall(): Boolean;
begin
  KillRunningWavhop();
  Result := True;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
  begin
    // Always remove the HKCU Run auto-start entry on uninstall, even if it was toggled from inside the app
    RegDeleteValue(HKEY_CURRENT_USER, 'Software\Microsoft\Windows\CurrentVersion\Run', 'Wavhop');
    // Ensure %LOCALAPPDATA%\Wavhop (DPAPI config & credentials) is completely removed
    DelTree(ExpandConstant('{localappdata}\Wavhop'), True, True, True);
  end;
end;
