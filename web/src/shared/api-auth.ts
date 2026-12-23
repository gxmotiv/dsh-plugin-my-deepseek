import { accountHeaderFor, nativeFetch } from './account.js'
import { shouldRouteToAccount } from './account-routing.js'
import { isLocalGatewayMode } from './local-gateway.js'

export const accountRequestActive = (): boolean => !isLocalGatewayMode() && accountHeaderFor(null) !== null
export const accountShouldHandle = (headers: HeadersInit | undefined): boolean =>
  !isLocalGatewayMode() && shouldRouteToAccount(accountRequestActive(), headers)

export const dispatchAccountRequest = (
  url: string,
  init: { method: string; headers: Record<string, string>; body?: string; bodyBase64?: string },
  signal?: AbortSignal
): Promise<Response | null> => {
  if (isLocalGatewayMode()) return Promise.resolve(null)
  return nativeFetch({
    url, method: init.method, headers: init.headers,
    ...(init.body === undefined ? {} : { body: init.body }),
    ...(init.bodyBase64 === undefined ? {} : { bodyBase64: init.bodyBase64 }),
  }, signal)
}

export { reportAccountTokenRejected } from './account.js'
