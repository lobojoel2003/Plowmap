import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { patchStreets, type StreetPatch } from '#lib/server/network.js';
import { bool, ids, int, obj, oneOf, str, ValidationError } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

function tagList(v: unknown, name: string): string[] | undefined {
	if (v === undefined) return undefined;
	if (!Array.isArray(v) || v.length > 20) throw new ValidationError(`${name} must be a short list`);
	return v
		.map((t, i) => (str(t, `${name}[${i}]`, { max: 32 }) as string).toLowerCase())
		.filter(Boolean);
}

export const PATCH: RequestHandler = api(async ({ request }) => {
	const body = obj(await readJson(request));
	const streetIds = ids(body.ids, 'ids');
	const p = obj(body.patch, 'patch');
	const patch: StreetPatch = {};
	if ('name' in p) patch.name = str(p.name, 'name', { max: 120 });
	if ('priority' in p)
		patch.priority = int(p.priority, 'priority', { min: 1, max: 3 }) as 1 | 2 | 3;
	if ('tags' in p) patch.tags = tagList(p.tags, 'tags');
	if ('add_tags' in p) patch.addTags = tagList(p.add_tags, 'add_tags');
	if ('remove_tags' in p) patch.removeTags = tagList(p.remove_tags, 'remove_tags');
	if ('required' in p) patch.required = bool(p.required, 'required');
	if ('oneway' in p) patch.oneway = bool(p.oneway, 'oneway');
	if ('cul_de_sac' in p) patch.cul_de_sac = bool(p.cul_de_sac, 'cul_de_sac');
	if ('lanes' in p) patch.lanes = int(p.lanes, 'lanes', { min: 1, max: 12 });
	if ('passes' in p)
		patch.passes =
			p.passes === null ? null : (int(p.passes, 'passes', { min: 1, max: 2 }) as 1 | 2);
	if ('max_truck' in p)
		patch.max_truck =
			p.max_truck === null
				? null
				: oneOf(p.max_truck, 'max_truck', ['small', 'medium', 'large'] as const);
	if ('notes' in p) patch.notes = str(p.notes, 'notes', { max: 2000 });
	const updated = await patchStreets(streetIds, patch);
	return json({ updated });
});
