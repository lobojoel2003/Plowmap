import { describe, expect, it } from 'vitest';
import { plowedColor, routeColor, NOT_PLOWED_COLOR, ROUTE_COLORS } from './colors.js';
import {
	formatDistance,
	formatDuration,
	formatLength,
	formatWeight,
	minutesSince,
	timeAgo
} from './format.js';

const now = Date.UTC(2026, 11, 16, 12, 0, 0);
const ago = (min: number) => new Date(now - min * 60_000).toISOString();

describe('format', () => {
	it('says how long ago', () => {
		expect(timeAgo(null, now)).toBe('never');
		expect(timeAgo(ago(0.2), now)).toBe('just now');
		expect(timeAgo(ago(1), now)).toBe('1 minute ago');
		expect(timeAgo(ago(40), now)).toBe('40 minutes ago');
		expect(timeAgo(ago(75), now)).toBe('1 h 15 min ago');
		expect(timeAgo(ago(300), now)).toBe('5 hours ago');
		expect(timeAgo(ago(60 * 50), now)).toBe('2 days ago');
		expect(minutesSince(ago(30), now)).toBeCloseTo(30);
	});

	it('formats durations, distances and weights', () => {
		expect(formatDuration(42)).toBe('42 min');
		expect(formatDuration(120)).toBe('2 h');
		expect(formatDuration(134.4)).toBe('2 h 14 min');
		expect(formatDuration(undefined)).toBe('—');
		expect(formatDistance(30, 'imperial')).toBe('100 ft');
		expect(formatDistance(1609.344 * 0.42, 'imperial')).toBe('0.4 mi');
		expect(formatDistance(444, 'metric')).toBe('440 m');
		expect(formatDistance(1260, 'metric')).toBe('1.3 km');
		expect(formatLength(16.09344, 'imperial')).toBe('10.0 mi');
		expect(formatLength(3.2, 'metric')).toBe('3.2 km');
		expect(formatWeight(2000, 'metric')).toBe('2.0 t');
		expect(formatWeight(3000, 'imperial')).toBe('3.3 tons');
		expect(formatWeight(100, 'imperial')).toBe('220 lb');
	});

	it('picks colours', () => {
		expect(routeColor(1)).toBe(ROUTE_COLORS[0]);
		expect(routeColor(ROUTE_COLORS.length + 1)).toBe(ROUTE_COLORS[0]);
		expect(plowedColor(null)).toBe(NOT_PLOWED_COLOR);
		expect(plowedColor(30)).not.toBe(plowedColor(400));
	});
});
