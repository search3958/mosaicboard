import test from 'node:test';
import assert from 'node:assert/strict';

import {
  CORNER_C3,
  CORNER_C4,
  CORNER_C5,
  CORNER_C6,
  CORNER_D1_BASE,
  CORNER_D1_SLOPE,
  CORNER_D2_BASE,
  CORNER_D2_SLOPE,
  SQUIRCLE_EXTENSION,
  SQUIRCLE_PILL,
  cornerParams,
  cornerRadii,
  isSquareCorner,
  smoothCornerOutline,
  smoothCornerPath,
} from '../renderer/web/squircle.js';

const near = (actual, expected, epsilon = 1e-6) => {
  assert.ok(Math.abs(actual - expected) <= epsilon, `${actual} != ${expected} (±${epsilon})`);
};

function numbersIn(path) {
  return [...path.matchAll(/-?\d+(?:\.\d+)?/g)].map((match) => Number(match[0]));
}

function pointsOf(outline) {
  const points = [outline.start];
  for (const segment of outline.segments) {
    if (segment.type === 'C') points.push(segment.c1, segment.c2, segment.to);
    else points.push(segment.to);
  }
  return points;
}

const round = (value) => Math.round(value * 1000) / 1000;

// --- Constants ---------------------------------------------------------------------

test('keeps the handed-over corner constants verbatim', () => {
  assert.equal(SQUIRCLE_EXTENSION, 1.528665);
  assert.equal(CORNER_C3, 0.63148);
  assert.equal(CORNER_C4, 0.37282);
  assert.equal(CORNER_C5, 0.16905);
  assert.equal(CORNER_C6, 0.07491);
  assert.equal(CORNER_D1_BASE, 0.04);
  assert.equal(CORNER_D1_SLOPE, 0.75697);
  assert.equal(CORNER_D2_BASE, 0.18);
  assert.equal(CORNER_D2_SLOPE, 0.90847);
  assert.equal(SQUIRCLE_PILL, Number.POSITIVE_INFINITY);
});

// --- Corner geometry ---------------------------------------------------------------

test('resolves r, lx, ly and the control distances from the formula', () => {
  const params = cornerParams(20, 300, 200);
  near(params.r, 20);
  near(params.lx, SQUIRCLE_EXTENSION * 20);
  near(params.ly, SQUIRCLE_EXTENSION * 20);
  near(params.d1x, CORNER_D1_BASE * 20 + CORNER_D1_SLOPE * (params.lx - 20));
  near(params.d2x, CORNER_D2_BASE * 20 + CORNER_D2_SLOPE * (params.lx - 20));
  near(params.d1y, params.d1x);
  near(params.d2y, params.d2x);
  near(params.cx3, CORNER_C3 * 20);
  near(params.cy6, CORNER_C6 * 20);
  // The control points stay on the edge, between the corner and the lead-in point.
  assert.ok(params.lx - params.d1x > params.lx - params.d2x);
  assert.ok(params.lx - params.d2x > 0);
});

test('clamps a radius past half of the shorter side', () => {
  const params = cornerParams(999, 160, 48);
  near(params.r, 24);
  near(params.lx, Math.min(80, SQUIRCLE_EXTENSION * 24));
  near(params.ly, Math.min(24, SQUIRCLE_EXTENSION * 24), 0);
  // A pill: the vertical lead-in is the whole half side.
  near(params.d1y, 0.04 * 24);
  near(params.d2y, 0.18 * 24);
});

test('a very tight box never produces control points before the corner', () => {
  const params = cornerParams(10, 20, 100);
  near(params.r, 10);
  near(params.lx, 10);
  assert.ok(params.lx - params.d2x >= 0);
  assert.ok(params.d1x >= 0 && params.d2x >= 0);
  const outline = smoothCornerOutline(20, 100, 10);
  for (const [x, y] of pointsOf(outline)) {
    assert.ok(x >= -1e-9 && x <= 20 + 1e-9, `x out of the box: ${x}`);
    assert.ok(y >= -1e-9 && y <= 100 + 1e-9, `y out of the box: ${y}`);
  }
});

test('degenerate input becomes a plain rectangle', () => {
  near(cornerParams(0, 100, 50).r, 0);
  near(cornerParams(10, 0, 50).r, 0);
  near(cornerParams(10, 100, 0).r, 0);
  assert.equal(smoothCornerPath(0, 50, 10), 'M 0 0 Z');
  assert.equal(smoothCornerPath(100, 0, 10), 'M 0 0 Z');
  assert.equal(smoothCornerPath(Number.NaN, 50, 10), 'M 0 0 Z');
  assert.equal(smoothCornerPath(100, 50, 0), 'M 0 0 L 100 0 L 100 50 L 0 50 L 0 0 Z');
  assert.ok(isSquareCorner(0));
  assert.ok(isSquareCorner({ topLeft: 0, topRight: 0, bottomRight: 0, bottomLeft: 0 }));
  assert.ok(!isSquareCorner(4));
});

// --- Path -------------------------------------------------------------------------

test('draws four edges and three cubics per corner, clockwise, then closes', () => {
  const path = smoothCornerPath(300, 200, 20);
  assert.ok(path.startsWith('M '), path);
  assert.ok(path.endsWith(' Z'), path);
  assert.equal((path.match(/C /g) ?? []).length, 12);
  assert.equal((path.match(/L /g) ?? []).length, 4);
  assert.ok(!/NaN|Infinity|undefined/.test(path), path);
  // The path starts at the end of the top-left corner on the left edge and runs clockwise.
  const values = numbersIn(path);
  near(values[0], 0);
  near(values[1], round(SQUIRCLE_EXTENSION * 20));
});

test('every emitted number is finite and inside the element box', () => {
  for (const [w, h, r] of [[300, 200, 20], [48, 48, 24], [120, 40, 999], [16, 16, 4], [900, 90, 45]]) {
    const outline = smoothCornerOutline(w, h, r);
    for (const [x, y] of pointsOf(outline)) {
      assert.ok(Number.isFinite(x) && Number.isFinite(y), `${w}x${h} r${r}: ${x},${y}`);
      assert.ok(x >= -1e-9 && x <= w + 1e-9, `x ${x} outside 0..${w}`);
      assert.ok(y >= -1e-9 && y <= h + 1e-9, `y ${y} outside 0..${h}`);
    }
    assert.ok(!/NaN|Infinity/.test(smoothCornerPath(w, h, r)));
  }
});

test('is symmetric across both axes', () => {
  const w = 280;
  const h = 160;
  const outline = smoothCornerOutline(w, h, 18);
  const points = pointsOf(outline);
  const hasPoint = (x, y) => points.some(([px, py]) => Math.abs(px - x) < 0.002 && Math.abs(py - y) < 0.002);
  for (const [x, y] of points) {
    assert.ok(hasPoint(w - x, y), `no horizontal mirror for ${x},${y}`);
    assert.ok(hasPoint(x, h - y), `no vertical mirror for ${x},${y}`);
  }
});

test('the top-left corner matches the published control-point table', () => {
  const r = 20;
  const outline = smoothCornerOutline(300, 200, r);
  const p = cornerParams(r, 300, 200);
  const [first, middle, last] = outline.segments;
  near(outline.start[0], 0);
  near(outline.start[1], p.ly);
  // Entering from the left edge: two controls climb that edge, then the curve
  // turns into the corner and ends at (cx6, cy3).
  assert.deepEqual(first.c1.map(round), [0, round(p.ly - p.d1y)]);
  assert.deepEqual(first.c2.map(round), [0, round(p.ly - p.d2y)]);
  assert.deepEqual(first.to.map(round), [round(CORNER_C6 * r), round(CORNER_C3 * r)]);
  // The middle curve is the symmetric part: (cx5, cy4) (cx4, cy5) (cx3, cy6).
  assert.deepEqual(middle.c1.map(round), [round(CORNER_C5 * r), round(CORNER_C4 * r)]);
  assert.deepEqual(middle.c2.map(round), [round(CORNER_C4 * r), round(CORNER_C5 * r)]);
  assert.deepEqual(middle.to.map(round), [round(CORNER_C3 * r), round(CORNER_C6 * r)]);
  // Leaves along the top edge.
  assert.deepEqual(last.c1.map(round), [round(p.lx - p.d2x), 0]);
  assert.deepEqual(last.c2.map(round), [round(p.lx - p.d1x), 0]);
  assert.deepEqual(last.to.map(round), [round(p.lx), 0]);
  // Never doubles back: x only grows and y only falls while the corner turns.
  let previousX = -1;
  let previousY = Infinity;
  for (const segment of outline.segments.slice(0, 3)) {
    for (const [x, y] of [segment.c1, segment.c2, segment.to]) {
      assert.ok(x >= previousX - 1e-9, `x went backwards at ${x}`);
      assert.ok(y <= previousY + 1e-9, `y went backwards at ${y}`);
      previousX = x;
      previousY = y;
    }
  }
});

test('a square with r = half the side lands on the circular corner', () => {
  // With no room left for the lead-in, the construction reduces to the classic
  // three-cubic quarter circle: the 45° point sits r * (1 - 1/sqrt(2)) from the
  // corner on both axes.
  const r = 24;
  const outline = smoothCornerOutline(48, 48, r);
  const middle = outline.segments[1];
  assert.equal(middle.type, 'C');
  const start = outline.segments[0].to;
  const at = (t) => {
    const p0 = start;
    const p1 = middle.c1;
    const p2 = middle.c2;
    const p3 = middle.to;
    const u = 1 - t;
    return [
      u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
      u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1],
    ];
  };
  const diagonal = r * (1 - Math.SQRT1_2);
  const [x, y] = at(0.5);
  near(x, diagonal, 0.05);
  near(y, diagonal, 0.05);
});

test('per-corner radii leave the square corners alone', () => {
  const path = smoothCornerPath(300, 200, { topLeft: 24, topRight: 24, bottomRight: 0, bottomLeft: 0 });
  assert.equal((path.match(/C /g) ?? []).length, 6);
  const outline = smoothCornerOutline(300, 200, { topLeft: 24, topRight: 24, bottomRight: 0, bottomLeft: 0 });
  const points = pointsOf(outline);
  assert.ok(points.some(([x, y]) => Math.abs(x - 300) < 1e-9 && Math.abs(y - 200) < 1e-9), 'bottom-right stays sharp');
  assert.ok(points.some(([x, y]) => Math.abs(x) < 1e-9 && Math.abs(y - 200) < 1e-9), 'bottom-left stays sharp');
  assert.deepEqual(cornerRadii({ topLeft: 24, bottomRight: 8 }), {
    topLeft: 24, topRight: 0, bottomRight: 8, bottomLeft: 0,
  });
});

test('a chat bubble can round one corner less than the others', () => {
  const path = smoothCornerPath(240, 64, { topLeft: 16, topRight: 16, bottomRight: 4, bottomLeft: 16 });
  assert.equal((path.match(/C /g) ?? []).length, 12);
  const outline = smoothCornerOutline(240, 64, { topLeft: 16, topRight: 16, bottomRight: 4, bottomLeft: 16 });
  const br = pointsOf(outline).filter(([x, y]) => x > 200 && y > 40);
  assert.ok(br.every(([x]) => x <= 240 + 1e-9));
  assert.ok(!/NaN|Infinity/.test(path));
});

test('a pill keeps a pill radius whatever the width', () => {
  for (const width of [40, 120, 480]) {
    const path = smoothCornerPath(width, 48, SQUIRCLE_PILL);
    assert.equal((path.match(/C /g) ?? []).length, 12);
    const params = cornerParams(SQUIRCLE_PILL, width, 48);
    const r = Math.min(width / 2, 24);
    near(params.r, r);
    near(params.ly, Math.min(24, SQUIRCLE_EXTENSION * r));
    near(params.lx, Math.min(width / 2, SQUIRCLE_EXTENSION * r));
  }
});

test('rounds the output to a compact, parseable path', () => {
  const path = smoothCornerPath(320.5, 180.25, 17.5);
  for (const value of numbersIn(path)) assert.ok(Number.isFinite(value));
  assert.ok(path.length < 700, `path too long: ${path.length}`);
});
