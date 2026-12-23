; Per-user installer: no administrator rights needed. Called by package.sh.
Unicode true
SetCompressor /SOLID lzma
!include MUI2.nsh
!include FileFunc.nsh

!define UNINSTALL "Software\Microsoft\Windows\CurrentVersion\Uninstall\Sinatura"

Name "Sinatura"
OutFile "${OUTPUT}"
RequestExecutionLevel user
; Fixed on purpose: updating and uninstalling delete the app and runtime folders in here.
InstallDir "$LOCALAPPDATA\Programs\Sinatura"

VIProductVersion "${VERSION}.0"
VIAddVersionKey ProductName "Sinatura"
VIAddVersionKey FileDescription "Sinatura installer"
VIAddVersionKey CompanyName "Aiazo"
VIAddVersionKey LegalCopyright "Aiazo"
VIAddVersionKey FileVersion "${VERSION}"
VIAddVersionKey ProductVersion "${VERSION}"

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_FINISHPAGE_RUN "$INSTDIR\Sinatura.exe"
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"
!insertmacro MUI_LANGUAGE "SpanishInternational"
!insertmacro MUI_LANGUAGE "Spanish"
!insertmacro MUI_LANGUAGE "Galician"

Section
    ; Jar names carry versions, so clear out the previous release first.
    RMDir /r "$INSTDIR\app"
    RMDir /r "$INSTDIR\runtime"
    SetOutPath "$INSTDIR"
    File /r "${SOURCE}/*.*"
    WriteUninstaller "$INSTDIR\Uninstall.exe"
    CreateShortcut "$SMPROGRAMS\Sinatura.lnk" "$INSTDIR\Sinatura.exe"

    ; List the app under "Open with" for PDFs; the default viewer stays as it is.
    WriteRegStr HKCU "Software\Classes\Sinatura.pdf" "" "PDF"
    WriteRegStr HKCU "Software\Classes\Sinatura.pdf\shell\open\command" "" '"$INSTDIR\Sinatura.exe" "%1"'
    WriteRegStr HKCU "Software\Classes\.pdf\OpenWithProgids" "Sinatura.pdf" ""
    WriteRegStr HKCU "Software\Classes\Applications\Sinatura.exe" "FriendlyAppName" "Sinatura"
    WriteRegStr HKCU "Software\Classes\Applications\Sinatura.exe\shell\open\command" "" '"$INSTDIR\Sinatura.exe" "%1"'
    WriteRegStr HKCU "Software\Classes\Applications\Sinatura.exe\SupportedTypes" ".pdf" ""

    WriteRegStr HKCU "${UNINSTALL}" "DisplayName" "Sinatura"
    WriteRegStr HKCU "${UNINSTALL}" "DisplayVersion" "${VERSION}"
    WriteRegStr HKCU "${UNINSTALL}" "DisplayIcon" "$INSTDIR\Sinatura.exe"
    WriteRegStr HKCU "${UNINSTALL}" "Publisher" "Aiazo"
    WriteRegStr HKCU "${UNINSTALL}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
    WriteRegStr HKCU "${UNINSTALL}" "QuietUninstallString" '"$INSTDIR\Uninstall.exe" /S'
    WriteRegDWORD HKCU "${UNINSTALL}" "NoModify" 1
    WriteRegDWORD HKCU "${UNINSTALL}" "NoRepair" 1
    ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
    WriteRegDWORD HKCU "${UNINSTALL}" "EstimatedSize" $0
    System::Call 'shell32::SHChangeNotify(i 0x08000000, i 0, p 0, p 0)'
SectionEnd

Section Uninstall
    RMDir /r "$INSTDIR\app"
    RMDir /r "$INSTDIR\runtime"
    Delete "$INSTDIR\Sinatura.exe"
    Delete "$INSTDIR\Uninstall.exe"
    RMDir "$INSTDIR"
    Delete "$SMPROGRAMS\Sinatura.lnk"
    DeleteRegKey HKCU "Software\Classes\Sinatura.pdf"
    DeleteRegKey HKCU "Software\Classes\Applications\Sinatura.exe"
    DeleteRegValue HKCU "Software\Classes\.pdf\OpenWithProgids" "Sinatura.pdf"
    DeleteRegKey HKCU "${UNINSTALL}"
    System::Call 'shell32::SHChangeNotify(i 0x08000000, i 0, p 0, p 0)'
SectionEnd
