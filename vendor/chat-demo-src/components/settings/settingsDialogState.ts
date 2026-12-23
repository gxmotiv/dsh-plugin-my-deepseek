import { create } from 'zustand'
import { useSettings } from '../../services/settings.js'
import { accountState } from '../../../../web/src/shared/account.js'
import { isLocalGatewayMode, nativeGateway } from '../../../../web/src/shared/local-gateway.js'

export type SettingsSection = 'general' | 'data' | 'models'
export const useSettingsDialog = create(() => ({ open: false, section: 'general' as SettingsSection }))
export const openSettings = (section: SettingsSection) => useSettingsDialog.setState({ open: true, section })
export const closeSettings = () => useSettingsDialog.setState({ open: false })

export const ensureApiKey = () => {
  if (isLocalGatewayMode() && nativeGateway()) return true
  if (useSettings.getState().apiKey || accountState().phase === 'signed-in') return true
  openSettings('data')
  return false
}
