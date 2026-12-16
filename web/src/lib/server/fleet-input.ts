import { validPin } from './auth';
import type { TruckInput } from './network';
import { bool, int, num, obj, oneOf, str, ValidationError } from './validate';

export function truckInput(raw: unknown): TruckInput {
	const b = obj(raw);
	const pin = str(b.pin, 'pin', { optional: true, max: 16 });
	if (pin && !validPin(pin)) throw new ValidationError('The PIN must be 4 to 8 digits');
	return {
		name: str(b.name, 'name', { min: 1, max: 80 }) as string,
		size: oneOf(b.size, 'size', ['small', 'medium', 'large'] as const) as
			'small' | 'medium' | 'large',
		depot_id:
			b.depot_id === null || b.depot_id === undefined
				? null
				: (int(b.depot_id, 'depot_id', { min: 1 }) as number),
		salt_capacity_kg: num(b.salt_capacity_kg, 'salt_capacity_kg', {
			min: 50,
			max: 50000
		}) as number,
		plow_speed_kph: num(b.plow_speed_kph, 'plow_speed_kph', { min: 3, max: 90 }) as number,
		deadhead_speed_kph: num(b.deadhead_speed_kph, 'deadhead_speed_kph', {
			min: 5,
			max: 130
		}) as number,
		max_shift_min:
			b.max_shift_min === null || b.max_shift_min === undefined || b.max_shift_min === ''
				? null
				: (num(b.max_shift_min, 'max_shift_min', { min: 15, max: 1440 }) as number),
		active: bool(b.active, 'active', { optional: true }) ?? true,
		pin: pin || null
	};
}

export function placeInput(raw: unknown) {
	const b = obj(raw);
	return {
		name: str(b.name, 'name', { min: 1, max: 80 }) as string,
		lon: num(b.lon, 'lon', { min: -180, max: 180 }) as number,
		lat: num(b.lat, 'lat', { min: -90, max: 90 }) as number
	};
}
