import type { ChatModel } from '../../../vendor/chat-demo-src/services/api/types.js'
import { gatewayContextWindow, gatewayMaxTokens, isLocalGatewayMode, selectedGatewayModel } from './local-gateway.js'

export const FALLBACK_MODEL: ChatModel = 'deepseek-flash'
export const FALLBACK_BUDGET = { windowTokens: 64_000, outputTokens: 8_000 } as const
export type ContextBudget = { windowTokens: number; outputTokens: number }
type ModelResolver = () => ChatModel | null
type BudgetResolver = () => ContextBudget | null
let resolver: ModelResolver | null = null
let budgetResolver: BudgetResolver | null = null
export const installModelResolver = (next: ModelResolver | null): void => { resolver = next }
export const installBudgetResolver = (next: BudgetResolver | null): void => { budgetResolver = next }
export const currentModel = (): ChatModel => isLocalGatewayMode() ? selectedGatewayModel() : resolver?.() ?? FALLBACK_MODEL
export const currentBudget = (): ContextBudget => isLocalGatewayMode()
  ? { windowTokens: gatewayContextWindow(), outputTokens: gatewayMaxTokens() }
  : budgetResolver?.() ?? FALLBACK_BUDGET
