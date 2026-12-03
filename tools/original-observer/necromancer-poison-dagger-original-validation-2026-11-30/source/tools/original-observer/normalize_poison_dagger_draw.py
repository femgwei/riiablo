"""Normalize the bounded, equipped Poison Dagger original D2Gfx capture."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path


def normalize(worker, run_id):
    job = json.loads((worker / 'private-capture-job.json').read_text(encoding='utf8'))
    if any(b['scenario']['skill'] != 73 for b in job['batches']):
        raise ValueError('Not a Poison Dagger capture job')
    wrapper = json.loads((worker / 'summary.json').read_text(encoding='utf8'))
    session = json.loads((worker / 'capture-run/process-session/summary.json').read_text(encoding='utf8'))
    orchestration = json.loads((worker / 'capture-run/orchestrator.json').read_text(encoding='utf8'))
    action = next(a for a in session['actions'] if 'native_result' in a)
    identity = json.loads(next(worker.rglob('teeth-target/identity.json')).read_text(encoding='utf8'))
    trace = next(worker.rglob('d2gfx-call-trace.jsonl'))
    rows = [json.loads(line) for line in trace.read_text(encoding='utf8').splitlines() if line.strip()]
    draws = []
    groups = {}
    deaths = Counter()
    for row in rows:
        cell = row.get('cell', {})
        if cell.get('unit_type') == 1 and cell.get('unit_index') == 19:
            deaths[cell.get('mode')] += 1
        if (cell.get('unit_type'), cell.get('unit_index'), cell.get('mode')) != (0, 2, 7):
            continue
        item = {k: row.get(k) for k in ['tick', 'elapsed_ms', 'name', 'screen_x', 'screen_y', 'window_state', 'cell']}
        draws.append(item)
        token, component, armor, mode, weapon = [cell.get(k, '').strip()
            for k in ['token', 'component_token', 'armor', 'mode_token', 'hit_class']]
        resource = 'data/global/chars/{0}/{1}/{0}{1}{2}{3}{4}.dcc'.format(
            token, component, armor, mode, weapon)
        group = groups.setdefault(resource, dict(resource_candidate=resource, component=cell['component'],
            component_token=component, armor=armor, weapon_class=weapon, frames=set(),
            path_directions=set(), draw_count=0))
        group['frames'].add(cell['frame'])
        group['path_directions'].add(cell['direction'])
        group['draw_count'] += 1
    for group in groups.values():
        group['frames'] = sorted(group['frames'])
        group['path_directions'] = sorted(group['path_directions'])
    return dict(schema=1, skill_id=73, run_id=run_id,
        runtime_status='observed_private_desktop_minimized_equipped_dagger_A1_partial',
        source_trace=trace.as_posix(), source_sha256=hashlib.sha256(trace.read_bytes()).hexdigest(),
        native_collector=action['native_result'], outer_status=wrapper['status'],
        preparation=action.get('teeth_target'), spawn_identity=identity,
        skill_input=action.get('skill_input'), equipment=orchestration['prepared_fixture'].get('equipment'),
        cleanup={k: wrapper.get(k) for k in ['desktop', 'cleanup_attention_required',
            'owned_game_closed', 'switched_desktop', 'global_input']},
        attack_draw_count=len(draws), attack_frames=sorted({d['cell']['frame'] for d in draws}),
        components=list(groups.values()), draws=draws,
        class19_mode_draws={str(k): v for k, v in deaths.items()},
        player_sampler_modes=action.get('client_animation_mode_ids'),
        player_sampler_expected_mode=action.get('client_animation_expected_mode_id'),
        player_sampler_action_observed=action.get('client_animation_skill_mode_observed'),
        limitations=['D2Gfx export parameters are not final pixels or independent DCC selection-hook evidence',
            'Class19 is not a GUID: death draws cannot be attributed to prepared target solely from these fields',
            'Does not distinguish physical hit damage from poison damage or prove poison-state palette',
            'Raw path directions are not DCC direction indices',
            'No native attack timing inferred from software-breakpoint elapsed_ms',
            'Resource candidates are derived from cell metadata, not observed loaded DCC filenames',
            'SH lit/A1/1hs and S3 lit/A1/1ht candidates are absent from local MPQ; their sprite selection remains unresolved'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--worker', type=Path, required=True)
    parser.add_argument('--run-id', required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--fixture', type=Path, required=True)
    args = parser.parse_args()
    data = normalize(args.worker, args.run_id)
    for path in [args.output, args.fixture]:
        path.write_text(json.dumps(data, indent=2) + '\n', encoding='utf8')
    print(json.dumps(dict(attack_draws=data['attack_draw_count'], components=len(data['components']),
        frames=data['attack_frames'], outer_status=data['outer_status'])))
