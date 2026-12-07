/** Only allow local page destinations; reject protocol-relative and encoded redirects. */
export function safeReturnTo(value: unknown): string {
  const unsafe = (text: string) => /[\\\s]/.test(text) || [...text].some((char) => char.charCodeAt(0) < 32);
  if (typeof value !== 'string' || !value.startsWith('/') || unsafe(value)) return '/';
  try {
    const decoded = decodeURIComponent(value);
    if (decoded.startsWith('//') || unsafe(decoded)) return '/';
    const url = new URL(value, 'https://ujcms.invalid');
    if (url.origin !== 'https://ujcms.invalid' || /^\/(?:login|register|member-api)(?:\/|$)/.test(url.pathname)) return '/';
    return `${url.pathname}${url.search}${url.hash}`;
  } catch {
    return '/';
  }
}
