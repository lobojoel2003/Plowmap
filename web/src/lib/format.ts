import type { Units } from './types';

export function timeAgo(iso: string | null | undefined, now = Date.now()): string {
	if (!iso) return 'never';
	const seconds = Math.max(0, Math.round((now - new Date(iso).getTime()) / 1000));
	if (seconds < 45) return 'just now';
	const minutes = Math.round(seconds / 60);
	if (minutes < 60) return `${minutes} minute${minutes === 1 ? '' : 's'} ago`;
	const hours = Math.floor(minutes / 60);
	const rest = minutes % 60;
	if (hours < 24) {
		if (hours < 3 && rest >= 5) return `${hours} h ${rest} min ago`;
		return `${hours} hour${hours === 1 ? '' : 's'} ago`;
	}
	const days = Math.round(hours / 24);
	return `${days} day${days === 1 ? '' : 's'} ago`;
}

export function minutesSince(iso: string | null | undefined, now = Date.now()): number | null {
	if (!iso) return null;
	return Math.max(0, (now - new Date(iso).getTime()) / 60000);
}

export function formatDuration(minutes: number | null | undefined): string {
	if (minutes === null || minutes === undefined || !Number.isFinite(minutes)) return '—';
	const m = Math.round(minutes);
	if (m < 60) return `${m} min`;
	const h = Math.floor(m / 60);
	const r = m % 60;
	return r ? `${h} h ${r} min` : `${h} h`;
}

export function formatDistance(meters: number, units: Units): string {
	if (units === 'metric') {
		if (meters < 950) return `${Math.max(10, Math.round(meters / 10) * 10)} m`;
		return `${(meters / 1000).toFixed(1)} km`;
	}
	const miles = meters / 1609.344;
	if (miles < 0.1) return `${Math.max(50, Math.round((meters * 3.28084) / 50) * 50)} ft`;
	return `${miles.toFixed(1)} mi`;
}

export function formatLength(km: number, units: Units): string {
	return units === 'metric' ? `${km.toFixed(1)} km` : `${(km / 1.609344).toFixed(1)} mi`;
}

export function formatClock(iso: string | null | undefined): string {
	if (!iso) return '';
	return new Date(iso).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
}

export function formatWeight(kg: number, units: Units): string {
	if (units === 'metric')
		return kg >= 1000 ? `${(kg / 1000).toFixed(1)} t` : `${Math.round(kg)} kg`;
	const tons = kg / 907.185;
	return tons >= 1 ? `${tons.toFixed(1)} tons` : `${Math.round(kg * 2.20462)} lb`;
}

export function pct(value: number, digits = 0): string {
	return `${(value * 100).toFixed(digits)}%`;
}
