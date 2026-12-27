const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const app = fs.readFileSync(path.join(__dirname, '../client/app.js'), 'utf8');
const quality = app.slice(app.indexOf('function streamQuality('), app.indexOf('function episodeControls('));
const selection = app.slice(app.indexOf('function streamFormat('), app.indexOf('function playbackName('));
const { streamQuality, streamFormat, streamRank, playbackChoices } = vm.runInNewContext(
  quality + selection + '\n({ streamQuality, streamFormat, streamRank, playbackChoices })'
);

test('filename supplies resolution and container when the display label omits them', () => {
  const stream = { filename: 'Film.1080p.x264.AAC.mp4', label: 'HD MKV' };
  const format = streamFormat(stream);
  assert.equal(streamQuality(stream), '1080');
  assert.equal(format.container, 'mp4');
  assert.equal(format.video, 'h264');
  assert.equal(format.audio, 'aac');
  assert.equal(streamFormat({ filename: 'Film.720p.HEVC.DTS.mkv', label: 'MP4' }).container, 'mkv');
  assert.equal(streamQuality({ label: 'Film 720p' }), '720');
});

test('prefers formats supported by the browser and recognizes incompatible codecs', () => {
  const safariLike = type => type.startsWith('video/mp4') && !/hvc1|dtsc|mlpa|ec-3/.test(type);
  const good = { filename: 'Film.1080p.H.264.AAC.mp4' };
  const unknown = { filename: 'Film.1080p.mp4' };
  const hevc = { filename: 'Film.1080p.HEVC.AAC.mp4' };
  const dts = { filename: 'Film.1080p.x264.DTS.mp4' };
  const mkv = { filename: 'Film.1080p.x264.AAC.mkv' };
  assert.ok(streamRank(good, safariLike) > streamRank(unknown, safariLike));
  assert.ok(streamRank(unknown, safariLike) > streamRank(hevc, safariLike));
  assert.ok(streamRank(unknown, safariLike) > streamRank(dts, safariLike));
  assert.ok(streamRank(good, safariLike) > streamRank(mkv, safariLike));
  assert.ok(streamRank(mkv, type => type.startsWith('video/matroska')) > 0);
  assert.ok(streamRank({ filename: 'Film.x264.10bit.AAC.mp4' }, () => true) < streamRank(good, safariLike));
});

test('fallbacks are bounded to the selected resolution and never mix unknown heights', () => {
  const streams = [
    { id: 'a', filename: 'Film.1080p.mp4' }, { id: 'b', label: '720p' },
    { id: 'c', label: '1080p' }, { id: 'd', label: '1080p' }, { id: 'e', label: '1080p' },
    { id: 'f', label: 'Unknown' }
  ];
  assert.equal(playbackChoices(streams, '1080').map(s => s.id).join(','), 'a,c,d');
  assert.equal(playbackChoices(streams, '720').map(s => s.id).join(','), 'b');
  assert.equal(playbackChoices([streams[5], { id: 'g' }]).map(s => s.id).join(','), 'f');
  assert.equal(playbackChoices(streams, '2160').length, 0);
});
