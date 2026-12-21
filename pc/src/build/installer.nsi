; きなこプレイヤーPC NSIS インストーラー
; electron-builder の NSIS ターゲットは Linux ビルド時に wine が必要なため、
; win-unpacked を直接包む自前スクリプトで作る（makensis は electron-builder
; キャッシュ同梱の Linux 版を使う。build.sh 参照）。
; ユーザー単位インストール（管理者権限不要）、インストール先変更可、
; デスクトップ＋スタートメニューにショートカット、アンインストールで
; %AppData% のデータ（プレイリスト・更新コード）は消さない。
;
; 必須 define（build.sh が -D で渡す）:
;   APP_DIR   … dist/win-unpacked のパス
;   OUT_FILE  … 出力インストーラー exe のパス
;   VERSION   … 例 0.1.2

Unicode True
RequestExecutionLevel user
SetCompressor /SOLID lzma

!define PRODUCT_NAME "きなこプレイヤーPC"
!define PRODUCT_EXE "きなこプレイヤーPC.exe"
!define REG_KEY "Software\kinako-player-pc"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\kinako-player-pc"

Name "${PRODUCT_NAME}"
OutFile "${OUT_FILE}"
InstallDir "$LOCALAPPDATA\Programs\${PRODUCT_NAME}"
InstallDirRegKey HKCU "${REG_KEY}" "InstallDir"
BrandingText "${PRODUCT_NAME} v${VERSION}"

VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "${PRODUCT_NAME}"
VIAddVersionKey "FileDescription" "${PRODUCT_NAME} インストーラー"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${VERSION}"
VIAddVersionKey "CompanyName" "kinako"
VIAddVersionKey "LegalCopyright" "kinako"

!include "MUI2.nsh"
!define MUI_ICON "icon.ico"
!define MUI_UNICON "icon.ico"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\${PRODUCT_EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "${PRODUCT_NAME} を起動する"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "Japanese"
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ; 起動中だとファイルが上書きできないので、先に閉じてもらう
  retry:
  FindWindow $0 "" "${PRODUCT_NAME}"
  IntCmp $0 0 done
  MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION \
    "${PRODUCT_NAME} が起動しています。閉じてから「再試行」を押してください。" \
    IDRETRY retry
  Abort
  done:
FunctionEnd

Section "インストール" SecInstall
  SetOutPath "$INSTDIR"
  File /r "${APP_DIR}/*.*"

  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "${REG_KEY}" "InstallDir" "$INSTDIR"

  CreateShortcut "$DESKTOP\${PRODUCT_NAME}.lnk" "$INSTDIR\${PRODUCT_EXE}"
  CreateDirectory "$SMPROGRAMS\${PRODUCT_NAME}"
  CreateShortcut "$SMPROGRAMS\${PRODUCT_NAME}\${PRODUCT_NAME}.lnk" "$INSTDIR\${PRODUCT_EXE}"
  CreateShortcut "$SMPROGRAMS\${PRODUCT_NAME}\アンインストール.lnk" "$INSTDIR\Uninstall.exe"

  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayName" "${PRODUCT_NAME}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "Publisher" "kinako"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\${PRODUCT_EXE}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  ; 誤って広いフォルダを消さないよう、exe がある場所だけ消す
  IfFileExists "$INSTDIR\${PRODUCT_EXE}" +2
    Abort "インストール先が確認できないため中止しました。"
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\${PRODUCT_NAME}.lnk"
  RMDir /r "$SMPROGRAMS\${PRODUCT_NAME}"
  DeleteRegKey HKCU "${UNINSTALL_KEY}"
  DeleteRegKey HKCU "${REG_KEY}"
  ; %AppData%\きなこプレイヤーPC（プレイリスト・★レート・更新コード）は残す
SectionEnd
