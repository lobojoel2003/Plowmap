import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { getSettings, updateSettings } from '#lib/server/network.js';
import type { Settings } from '#lib/types.js';
import { bool, lonLat, num, obj, oneOf, str, ValidationError } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => json(await getSettings()));

export const PATCH: RequestHandler = api(async ({ request }) => {
	const b = obj(await readJson(request));
	const patch: Partial<Settings> = {};
	if ('townName' in b) patch.townName = str(b.townName, 'townName', { min: 1, max: 120 });
	if ('units' in b) patch.units = oneOf(b.units, 'units', ['imperial', 'metric'] as const);
	if ('center' in b) patch.center = lonLat(b.center, 'center');
	if ('zoom' in b) patch.zoom = num(b.zoom, 'zoom', { min: 3, max: 20 });
	if ('basemapStyleUrl' in b) {
		const url = str(b.basemapStyleUrl, 'basemapStyleUrl', { max: 500 }) as string;
		if (url && !/^https?:\/\//.test(url))
			throw new ValidationError('The basemap style must be an http(s) URL');
		patch.basemapStyleUrl = url;
	}
	if ('publicShowTrucks' in b)
		patch.publicShowTrucks = bool(b.publicShowTrucks, 'publicShowTrucks');
	if ('maxShiftMin' in b)
		patch.maxShiftMin = num(b.maxShiftMin, 'maxShiftMin', { min: 15, max: 1440 });
	if ('timeLimitS' in b) patch.timeLimitS = num(b.timeLimitS, 'timeLimitS', { min: 1, max: 300 });
	if ('saltRateKgPerLaneKm' in b)
		patch.saltRateKgPerLaneKm = num(b.saltRateKgPerLaneKm, 'saltRateKgPerLaneKm', {
			min: 0,
			max: 2000
		});
	return json(await updateSettings(patch));
});
