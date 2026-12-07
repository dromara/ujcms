import type { ApiBody } from '#shared/types/api';
import { apiFetch } from './http';

export async function memberRequest<T = unknown>(action: string, body: Record<string, unknown>, method: 'POST' | 'PUT' = 'POST'): Promise<ApiBody<T>> {
  const response = await fetch(`/member-api/${action}`, {
    method,
    headers: { 'content-type': 'application/json', accept: 'application/json' },
    body: JSON.stringify(body),
  });
  const result = (await response.json()) as ApiBody<T>;
  if (!response.ok || (result.status !== 0 && ![100, 1010, 1011, 1020, 1021].includes(result.status))) {
    throw new Error(response.status === 401 ? '登录已过期，请重新登录后提交。' : result.message || '请求失败，请稍后重试。');
  }
  return result;
}

export async function encryptPassword(password: string): Promise<string> {
  const [key, { sm2 }] = await Promise.all([apiFetch<string>('/api/env/client-public-key'), import('sm-crypto')]);
  // Same C1C3C2 encoding as the console and FreeMarker member pages.
  const hex = '04' + sm2.doEncrypt(password, key.trim().replace(/^"|"$/g, ''), 1);
  return btoa(
    hex
      .match(/.{2}/g)!
      .map((byte) => String.fromCharCode(parseInt(byte, 16)))
      .join(''),
  );
}

export const errorMessage = (error: unknown): string => (error instanceof Error ? error.message : '请求失败，请稍后重试。');
