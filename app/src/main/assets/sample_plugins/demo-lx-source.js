/**
 * @name Sonora 示例自定义音源 (LX v2 规范模板)
 * @description 演示如何通过 globalThis.lx 声明支持音质并响应音频流解析请求。请替换为合法开放音频服务地址。
 * @version 1.0.0
 * @author Sonora Team
 * @homepage https://github.com/ion-lgb/Sonora
 */

const { EVENT_NAMES, request, on, send, utils } = globalThis.lx;

const sources = {
  demo: {
    name: '开放演示源',
    type: 'music',
    actions: ['musicUrl', 'lyric'],
    qualitys: ['128k', '320k', 'flac', 'flac24bit'],
  },
};

on(EVENT_NAMES.request, ({ source, action, info }) => {
  if (action === 'musicUrl') {
    const songId = info.musicInfo?.songmid || info.musicInfo?.id || '';
    const quality = info.type || '320k';
    const token = utils.crypto.md5(`${songId}:${quality}:sonora-demo`);

    // 真实插件中请使用 request(apiUrl, { method: 'GET', headers: ... }, (err, resp) => ...) 请求您自己的开放服务端点
    if (info.musicInfo?.demoAudioBaseURL) {
      return Promise.resolve({
        url: `${info.musicInfo.demoAudioBaseURL}?id=${encodeURIComponent(songId)}&q=${quality}&sign=${token}`,
        headers: {
          'X-Sonora-Quality': quality,
        },
      });
    }
    return Promise.reject(new Error(`演示源未配置后端流媒体服务 (${source}/${quality})`));
  }

  if (action === 'lyric') {
    return Promise.resolve({
      lyric: '[00:00.00]Sonora 示例自定义音源歌词\n[00:04.00]请在插件中心导入您的音源脚本以在线解析歌词与无损音频流',
      tlyric: '[00:00.00]Sonora Demo Custom Source Lyric\n[00:04.00]Import your own JS source plugin to stream audio',
    });
  }

  return Promise.reject(new Error(`Unsupported action: ${action}`));
});

send(EVENT_NAMES.inited, {
  openDevTools: false,
  sources,
});
