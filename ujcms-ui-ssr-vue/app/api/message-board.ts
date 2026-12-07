import type { MessageBoard, MessageBoardType, PagedModel } from '#shared/types/api';
import { apiFetch, type SearchParams } from './http';

export const fetchMessageTypes = (siteId?: string) => apiFetch<MessageBoardType[]>('/api/message-board-type', { searchParams: { siteId } });
export const fetchMessagePage = (searchParams: SearchParams) => apiFetch<PagedModel<MessageBoard>>('/api/message-board/page', { searchParams });
export const fetchMessage = (id: string) => apiFetch<MessageBoard>(`/api/message-board/${encodeURIComponent(id)}`);
