export interface Toast {
	id: number;
	kind: 'ok' | 'error' | 'info';
	text: string;
}

let next = 1;
export const toasts = $state<Toast[]>([]);

export function toast(text: string, kind: Toast['kind'] = 'ok', ms = 4500): void {
	const id = next++;
	toasts.push({ id, kind, text });
	setTimeout(() => dismiss(id), ms);
}

export function toastError(err: unknown): void {
	toast(err instanceof Error ? err.message : String(err), 'error', 7000);
}

export function dismiss(id: number): void {
	const i = toasts.findIndex((t) => t.id === id);
	if (i >= 0) toasts.splice(i, 1);
}
