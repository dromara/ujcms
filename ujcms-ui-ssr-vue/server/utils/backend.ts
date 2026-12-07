import type { H3Event } from 'h3';

/** Spring backend origin (see nuxt.config.ts). Read at request time so a built `.output` honours the variable too. */
export const backendOrigin = (): string => process.env.UJCMS_API_BASE ?? 'http://localhost:8080';

/**
 * Headers that tell the backend who is really calling.
 *
 * The backend limits login attempts, SMS sending and captcha use per client address, and its login-session list
 * shows where and from which browser a member signed in. A request relayed by this server would otherwise always
 * come from this server's own address with Node's user agent: every visitor would share one rate-limit bucket and
 * one attacker could lock everybody out. So this hop does what every reverse proxy does: it appends the address
 * of its own peer to `X-Forwarded-For` (never trusting what the header already said) and passes the browser's
 * user agent through.
 *
 * The backend must be told how many proxies to count back: `ujcms.ip-proxy-depth: 1` when browsers reach this
 * server directly, `2` when a reverse proxy sits in front of it, and so on.
 */
export function clientHeaders(event: H3Event): Record<string, string> {
  // A dual-stack listener reports an IPv4 peer as `::ffff:203.0.113.9`; pass the plain IPv4 form on.
  const peer = event.node.req.socket.remoteAddress?.replace(/^::ffff:(?=\d+\.\d+\.\d+\.\d+$)/i, '');
  const forwardedFor = [getHeader(event, 'x-forwarded-for'), peer].filter(Boolean).join(', ');
  const userAgent = getHeader(event, 'user-agent');
  return {
    ...(forwardedFor ? { 'x-forwarded-for': forwardedFor } : {}),
    ...(userAgent ? { 'user-agent': userAgent } : {}),
  };
}
