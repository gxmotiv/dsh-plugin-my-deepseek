export const LOCAL_GATEWAY_ROOT = 'http://127.0.0.1:8787'
export const LOCAL_GATEWAY_ORIGIN = `${LOCAL_GATEWAY_ROOT}/v1`

type GatewayNativePlugin = {
  enterProviderKey(options: { providerId: string }): Promise<{ saved: boolean; providerId: string }>
  removeProviderKey(options: { providerId: string }): Promise<void>
  testProviderKey(options: { providerId: string }): Promise<{
    status: number; ok: boolean; message?: string; models?: string[]; headers?: Record<string, string>
  }>
  gatewayStatus(): Promise<{ running: boolean; baseUrl: string }>
}

export const isLocalGatewayMode = (): boolean => {
  if (typeof window === 'undefined') return false
  return window.location.hostname === 'localhost' || window.location.hostname === '127.0.0.1'
}

export const nativeGateway = (): GatewayNativePlugin | undefined => {
  const capacitor = (globalThis as unknown as {
    Capacitor?: { isPluginAvailable?: (name: string) => boolean; Plugins?: Record<string, unknown> }
  }).Capacitor
  if (!capacitor?.isPluginAvailable?.('LocalGateway')) return undefined
  return capacitor.Plugins?.LocalGateway as GatewayNativePlugin | undefined
}

const modelKey = (session: string) => `local-gateway:model:${session}`
const modeKey = 'local-gateway:mode'
const maxKey = 'local-gateway:high-max-tokens'
const read = (key: string): string | null => { try { return localStorage.getItem(key) } catch { return null } }
const write = (key: string, value: string) => { try { localStorage.setItem(key, value) } catch { /* private WebView mode */ } }
let activeSession = 'new'

export const setActiveGatewaySession = (id: string | null) => { activeSession = id ?? 'new' }
export const activeGatewaySession = () => activeSession
export const selectedGatewayModel = (session = activeSession) => read(modelKey(session)) ?? 'auto'
export const setSelectedGatewayModel = (model: string, session = activeSession) => write(modelKey(session), model)
export const gatewayMode = (): 'low' | 'high' => read(modeKey) === 'high' ? 'high' : 'low'
export const setGatewayMode = (mode: 'low' | 'high') => write(modeKey, mode)
export const highTokenLimit = (): 4096 | 8192 => read(maxKey) === '8192' ? 8192 : 4096
export const setHighTokenLimit = (value: 4096 | 8192) => write(maxKey, String(value))
export const gatewayMaxTokens = () => gatewayMode() === 'low' ? 512 : highTokenLimit()
export const gatewayContextWindow = () => {
  if (gatewayMode() !== 'high') return 32_000
  const model = selectedGatewayModel()
  if (model.startsWith('gemini/')) return 1_000_000
  if (model.startsWith('zai/')) return 128_000
  if (model.startsWith('cohere/') || model.startsWith('groq/')) return 128_000
  if (model.startsWith('openrouter/')) return 64_000
  if (model.startsWith('cloudflare/')) return 24_000
  return 32_000
}
