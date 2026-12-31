; Spotishit - an open music player framework.
; Copyright (C) 2026 Spotishit contributors.
; Distributed under the GNU Affero General Public License version 3 (AGPL-3.0).

#ifndef MyAppVersion
  #define MyAppVersion "1.4.1"
#endif

#ifndef SourceDir
  #define SourceDir "..\app-desktop\build\compose\binaries\main\app\Spotishit"
#endif

#ifndef OutputDir
  #define OutputDir "..\app-desktop\build\installer"
#endif

[Setup]
AppId={{8D6B2D47-5E1C-4A0D-B7C1-903A4B5D12A7}
AppName=Spotishit
AppVersion={#MyAppVersion}
AppPublisher=Spotishit Contributors
AppPublisherURL=https://github.com/AndrewKotin/spotishit
AppSupportURL=https://github.com/AndrewKotin/spotishit/issues
AppUpdatesURL=https://github.com/AndrewKotin/spotishit/releases
DefaultDirName={autopf}\Spotishit
DefaultGroupName=Spotishit
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
OutputDir={#OutputDir}
OutputBaseFilename=Spotishit-Setup-x64
SetupIconFile=..\app-desktop\src\main\resources\spotishit.ico
UninstallDisplayIcon={app}\Spotishit.exe
LicenseFile=..\..\LICENSE
Compression=lzma2/ultra64
SolidCompression=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
WizardStyle=modern
ChangesAssociations=yes
CloseApplications=yes

[Languages]
Name: "russian"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "autostart"; Description: "Запускать Spotishit вместе с Windows (свёрнутым в трей)"; GroupDescription: "Интеграция с Windows:"; Flags: unchecked
Name: "associations"; Description: "Ассоциировать аудиофайлы (.mp3, .flac, .wav, .ogg, .m4a)"; GroupDescription: "Интеграция с Windows:"; Flags: unchecked

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Spotishit"; Filename: "{app}\Spotishit.exe"; IconFilename: "{app}\Spotishit.exe"; AppUserModelID: "Spotishit.Desktop.Player"
Name: "{autodesktop}\Spotishit"; Filename: "{app}\Spotishit.exe"; IconFilename: "{app}\Spotishit.exe"; Tasks: desktopicon; AppUserModelID: "Spotishit.Desktop.Player"

[Registry]
; Optional launch at Windows startup (minimized to system tray)
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Spotishit"; ValueData: """{app}\Spotishit.exe"" --minimized"; Flags: uninsdeletevalue; Tasks: autostart

; Explicit AppUserModelID registration for Windows 11 Toast notifications & SMTC
Root: HKCU; Subkey: "Software\Classes\AppUserModelId\Spotishit.Desktop.Player"; ValueType: string; ValueName: "DisplayName"; ValueData: "Spotishit"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\AppUserModelId\Spotishit.Desktop.Player"; ValueType: string; ValueName: "IconBackgroundColor"; ValueData: "FF0A0A0A"

; Optional audio file associations (per-user ProgId + OpenWithProgids)
Root: HKCU; Subkey: "Software\Classes\Spotishit.AudioFile"; ValueType: string; ValueName: ""; ValueData: "Spotishit Audio File"; Flags: uninsdeletekey; Tasks: associations
Root: HKCU; Subkey: "Software\Classes\Spotishit.AudioFile\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: "{app}\Spotishit.exe,0"; Tasks: associations
Root: HKCU; Subkey: "Software\Classes\Spotishit.AudioFile\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\Spotishit.exe"" ""%1"""; Tasks: associations

Root: HKCU; Subkey: "Software\Classes\.mp3\OpenWithProgids"; ValueType: string; ValueName: "Spotishit.AudioFile"; ValueData: ""; Flags: uninsdeletevalue; Tasks: associations
Root: HKCU; Subkey: "Software\Classes\.flac\OpenWithProgids"; ValueType: string; ValueName: "Spotishit.AudioFile"; ValueData: ""; Flags: uninsdeletevalue; Tasks: associations
Root: HKCU; Subkey: "Software\Classes\.wav\OpenWithProgids"; ValueType: string; ValueName: "Spotishit.AudioFile"; ValueData: ""; Flags: uninsdeletevalue; Tasks: associations
Root: HKCU; Subkey: "Software\Classes\.ogg\OpenWithProgids"; ValueType: string; ValueName: "Spotishit.AudioFile"; ValueData: ""; Flags: uninsdeletevalue; Tasks: associations
Root: HKCU; Subkey: "Software\Classes\.m4a\OpenWithProgids"; ValueType: string; ValueName: "Spotishit.AudioFile"; ValueData: ""; Flags: uninsdeletevalue; Tasks: associations

[Run]
Filename: "{app}\Spotishit.exe"; Description: "{cm:LaunchProgram,Spotishit}"; Flags: nowait postinstall skipifsilent
