; 自定义安装页：是否创建桌面快捷方式（electron-builder nsis.include）
; 注意：electron-builder 会先用同一脚本编译卸载器（BUILD_UNINSTALLER），
; 那段构建里不应定义安装页函数，否则 NSIS 报 “function not referenced” 警告并被当作错误。
!include nsDialogs.nsh

!ifndef BUILD_UNINSTALLER

Var desktopShortcutCheckbox
Var desktopShortcutState

!macro customPageAfterChangeDir
  Page custom PageDesktopShortcut PageDesktopShortcutLeave
!macroend

Function PageDesktopShortcut
  nsDialogs::Create 1018
  Pop $0
  ${If} $0 == error
    Abort
  ${EndIf}
  ${NSD_CreateLabel} 0 0 100% 20u "是否在桌面创建快捷方式？"
  Pop $0
  ${NSD_CreateCheckbox} 0 28u 100% 14u "在桌面创建快捷方式"
  Pop $desktopShortcutCheckbox
  ${NSD_Check} $desktopShortcutCheckbox
  nsDialogs::Show
FunctionEnd

Function PageDesktopShortcutLeave
  ${NSD_GetState} $desktopShortcutCheckbox $desktopShortcutState
FunctionEnd

!macro customInstall
  ; 默认会创建快捷方式（installSection 的 addDesktopLink）；勾掉就删掉它
  ${If} $desktopShortcutState == 0
    Delete "$DESKTOP\${SHORTCUT_NAME}.lnk"
  ${EndIf}
!macroend

!endif
