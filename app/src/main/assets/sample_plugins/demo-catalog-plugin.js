/**
 * @name Sonora 示例目录插件 (开放目录规范模板)
 * @description 演示如何向 Sonora 扩展在线曲目搜索、歌单详情与歌词能力（与 LX 播放源通过 sourceKey 自动联动）。
 * @version 1.0.0
 * @author Sonora Team
 * @sourceKey demo
 */

globalThis.sonoraPlugin = {
  id: 'sonora-demo-catalog',
  name: '开放演示目录',
  sourceKey: 'demo',

  async search(query, page, limit) {
    const keyword = (query || '').trim();
    const demoTracks = [
      {
        id: 'demo-001',
        sourceKey: 'demo',
        title: keyword ? `${keyword} (Hi-Res 演示曲目)` : 'Ocean Waves (Hi-Res 演示曲目)',
        artist: 'Sonora Acoustic Ensemble',
        album: 'Native macOS Sessions',
        duration: 215,
        qualities: ['128k', '320k', 'flac', 'flac24bit'],
      },
      {
        id: 'demo-002',
        sourceKey: 'demo',
        title: 'Midnight Glass (标准/高品演示)',
        artist: 'Silicon Harmonics',
        album: 'Apple Music Tribute',
        duration: 184,
        qualities: ['128k', '320k'],
      },
    ];

    return {
      tracks: demoTracks,
      total: demoTracks.length,
      hasMore: false,
    };
  },

  async getLyric(track) {
    return {
      lrc: `[00:00.00]${track.title}\n[00:03.50]演唱：${track.artist}\n[00:08.00]支持按源实时切换 128k / 320k / FLAC / Hi-Res 音质`,
      tlyric: `[00:00.00]${track.title}\n[00:03.50]Artist: ${track.artist}\n[00:08.00]Dynamic multi-quality stream switching enabled`,
    };
  },
};
