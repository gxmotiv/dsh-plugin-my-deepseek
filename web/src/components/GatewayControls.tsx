import { useEffect, useState } from 'react'
import { useChatStore } from '../../../vendor/chat-demo-src/services/chat/store.js'
import {
  LOCAL_GATEWAY_ORIGIN, gatewayMode, highTokenLimit, setActiveGatewaySession,
  setGatewayMode, setHighTokenLimit, selectedGatewayModel, setSelectedGatewayModel,
} from '../shared/local-gateway.js'

type ModelItem = { id: string; provider?: string }
type Usage = { lastProvider?: { name?: string; id?: string }; rateHeaders?: Record<string, Record<string, string | number>> }

export const GatewayControls = () => {
  const activeId = useChatStore((state) => state.activeId)
  const [models, setModels] = useState<ModelItem[]>([])
  const [model, setModel] = useState('auto')
  const [mode, setMode] = useState<'low' | 'high'>(gatewayMode())
  const [maxTokens, setMaxTokens] = useState<4096 | 8192>(highTokenLimit())
  const [provider, setProvider] = useState('')
  const [online, setOnline] = useState(false)
  const [retryLeft, setRetryLeft] = useState(0)

  useEffect(() => {
    const session = activeId ?? 'new'
    setActiveGatewaySession(activeId)
    setModel(selectedGatewayModel(session))
  }, [activeId])

  useEffect(() => {
    const sync = () => fetch(`${LOCAL_GATEWAY_ORIGIN}/runtime`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ mode, maxTokens }),
    }).catch(() => undefined)
    void sync()
  }, [mode, maxTokens])

  useEffect(() => {
    let alive = true
    const load = async () => {
      try {
        const [health, response, usageResponse] = await Promise.all([
          fetch('http://127.0.0.1:8787/health'),
          fetch(`${LOCAL_GATEWAY_ORIGIN}/models`),
          fetch(`${LOCAL_GATEWAY_ORIGIN}/usage`),
        ])
        if (!health.ok || !response.ok) throw new Error('Gateway unavailable')
        const json = await response.json() as { data?: ModelItem[] }
        const usage = usageResponse.ok ? await usageResponse.json() as Usage : {}
        if (!alive) return
        setOnline(true); setModels(json.data ?? [])
        setProvider(usage.lastProvider?.name ?? usage.lastProvider?.id ?? '')
        const now = Date.now() / 1000
        const waits = Object.values(usage.rateHeaders ?? {}).map((h) => Number(h.retry_at_epoch ?? 0) - now).filter((n) => n > 0)
        setRetryLeft(waits.length ? Math.ceil(Math.min(...waits)) : 0)
      } catch {
        if (alive) { setOnline(false); setModels([]) }
      }
    }
    void load()
    const timer = window.setInterval(load, 5000)
    const countdown = window.setInterval(() => setRetryLeft((v) => Math.max(0, v - 1)), 1000)
    return () => { alive = false; window.clearInterval(timer); window.clearInterval(countdown) }
  }, [])

  const geminiContext = mode === 'high' && model.startsWith('gemini/')
  const chooseModel = (value: string) => {
    setModel(value); setSelectedGatewayModel(value, activeId ?? 'new')
  }

  return (
    <div data-testid="GatewayControls" style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8, padding: '6px 10px', borderBottom: '1px solid var(--dsc-border, #7774)', fontSize: 12 }}>
      <span aria-label="Gateway status" style={{ opacity: .75 }}>{online ? '● Local gateway online' : '○ Local gateway offline'}</span>
      <select aria-label="Model for this chat" value={model} onChange={(e) => chooseModel(e.target.value)} style={{ maxWidth: 250, minWidth: 120, padding: 5, borderRadius: 7 }}>
        <option value="auto">Auto · priority failover</option>
        {models.map((item) => <option key={item.id} value={item.id}>{item.provider ? `${item.provider}: ` : ''}{item.id}</option>)}
      </select>
      <button type="button" aria-pressed={mode === 'low'} onClick={() => { setMode('low'); setGatewayMode('low') }} style={{ padding: '5px 8px', borderRadius: 7, border: '1px solid var(--dsc-border, #7777)', background: mode === 'low' ? 'var(--dsc-button-bg, #8882)' : 'transparent', color: 'inherit' }}>Low traffic</button>
      <button type="button" aria-pressed={mode === 'high'} onClick={() => { setMode('high'); setGatewayMode('high') }} style={{ padding: '5px 8px', borderRadius: 7, border: '1px solid var(--dsc-border, #7777)', background: mode === 'high' ? 'var(--dsc-button-bg, #8882)' : 'transparent', color: 'inherit' }}>High token</button>
      {mode === 'high' ? <select aria-label="High token output limit" value={maxTokens} onChange={(e) => { const n = Number(e.target.value) as 4096 | 8192; setMaxTokens(n); setHighTokenLimit(n) }} style={{ padding: 5, borderRadius: 7 }}><option value={4096}>4K output</option><option value={8192}>8K output</option></select> : null}
      {geminiContext ? <span>Gemini long-context mode · up to 1M context tokens (model quota applies)</span> : null}
      {provider ? <span>Answered by {provider}</span> : null}
      {retryLeft > 0 ? <span role="status">Rate limit wait: {retryLeft}s</span> : null}
    </div>
  )
}
