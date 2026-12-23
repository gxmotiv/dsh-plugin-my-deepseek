export type HybridTokenStatus = {
  hasToken: boolean
  maskedToken: string
  updatedAt: string | null
}

export type GitHubDeviceStart = {
  userCode: string
  verificationUri: string
  expiresIn: number
  interval: number
}

export type GitHubPollResult = {
  status: 'pending' | 'slow_down' | 'authorized' | 'expired' | 'denied' | 'error'
  interval: number
  connected: boolean
  error?: string
}

export interface DeepSeekHybridAuthPlugin {
  getDeepSeekTokenStatus(): Promise<HybridTokenStatus>
  saveDeepSeekUserToken(options: { token: string }): Promise<HybridTokenStatus>
  clearDeepSeekUserToken(): Promise<HybridTokenStatus>
  validateDeepSeekUserToken(options?: { token?: string }): Promise<{
    valid: boolean
    httpStatus: number
    message: string
  }>
  startGitHubDeviceFlow(options: { clientId: string }): Promise<GitHubDeviceStart>
  pollGitHubDeviceFlow(): Promise<GitHubPollResult>
  getGitHubStatus(): Promise<{ connected: boolean }>
  disconnectGitHub(): Promise<void>
  backupDeepSeekToken(options: { passphrase: string }): Promise<{ gistId: string; message: string }>
  restoreDeepSeekToken(options: { passphrase: string }): Promise<HybridTokenStatus & { message: string }>
}

export const hybridAuthPlugin = (): DeepSeekHybridAuthPlugin | undefined => {
  const capacitor = (globalThis as unknown as {
    Capacitor?: { isPluginAvailable?: (name: string) => boolean; Plugins?: Record<string, unknown> }
  }).Capacitor
  if (!capacitor?.isPluginAvailable?.('DeepSeekHybridAuth')) return undefined
  return capacitor.Plugins?.DeepSeekHybridAuth as DeepSeekHybridAuthPlugin | undefined
}
