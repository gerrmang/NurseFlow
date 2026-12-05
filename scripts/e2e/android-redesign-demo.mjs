// Real MainActivity/Compose navigation in the app's fictional on-device demo. No server or real accounts.
import { execFile } from 'node:child_process';
import { promisify, parseArgs } from 'node:util';
import { mkdir, writeFile, readdir, unlink } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';
import { processScope, onTermination } from './process-scope.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const { values } = parseArgs({ options: { adb: { type: 'string' }, serial: { type: 'string' } } });
if (!values.adb || !values.serial) throw new Error('--adb와 --serial로 전용 테스트 기기를 지정하세요.');
const out = path.join(root, 'docs/verification/android-redesign');
const remoteVideo = '/sdcard/nurseflow-android-redesign.mp4';
const scope = processScope();
const adb = async (...args) => (await scope.execFile(values.adb, ['-s', values.serial, ...args],
  { windowsHide: true, timeout: 240_000, maxBuffer: 4 * 1024 * 1024 })).stdout;
const cleanupAdb = async (...args) => (await promisify(execFile)(values.adb, ['-s', values.serial, ...args],
  { windowsHide: true, timeout: 10_000 })).stdout;
let recorder, recordingPid;
let instrumenting = false;
async function finishRecording() {
  if (!recordingPid && recorder && recorder.exitCode === null) {
    const pid = (await cleanupAdb('shell', 'pidof', 'screenrecord').catch(() => '')).trim();
    if (/^\d+$/.test(pid)) recordingPid = pid;
  }
  if (recordingPid) {
    await cleanupAdb('shell', 'kill', '-2', recordingPid).catch(() => {});
    recordingPid = undefined;
  }
  if (recorder && recorder.exitCode === null) await Promise.race([
    new Promise(resolve => recorder.once('exit', resolve)), delay(10_000),
  ]);
}
const ending = onTermination(async () => {
  await finishRecording();
  if (instrumenting) await cleanupAdb('shell', 'am', 'force-stop', 'com.nurseflow.app').catch(() => {});
  await scope.stop();
});
try {
  if ((await adb('shell', 'getprop', 'sys.boot_completed')).trim() !== '1') throw new Error('에뮬레이터 부팅이 끝나지 않았습니다.');
  const existing = await adb('shell', 'pidof', 'screenrecord').catch(() => '');
  if (existing.trim()) throw new Error('기존 화면 녹화가 실행 중입니다. 전용 기기를 사용하세요.');
  await mkdir(out, { recursive: true });
  await adb('install', '-r', '-t', path.join(root, 'android/app/build/outputs/apk/debug/app-debug.apk'));
  await adb('install', '-r', '-t', path.join(root, 'android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'));
  for (const name of ['failure-admin.png', 'failure-nurse.png']) {
    await unlink(path.join(out, name)).catch(error => { if (error.code !== 'ENOENT') throw error; });
    await adb('shell', 'rm', '-f', `/sdcard/Android/data/com.nurseflow.app/files/android-redesign/${name}`);
  }
  recorder = scope.spawn(values.adb, ['-s', values.serial, 'shell', 'screenrecord', '--size', '720x1600', '--bit-rate', '2000000', '--time-limit', '180', remoteVideo],
    { windowsHide: true, stdio: 'ignore' });
  recorder.on('error', () => {});
  await delay(1000);
  const pid = (await adb('shell', 'pidof', 'screenrecord')).trim();
  if (!/^\d+$/.test(pid)) throw new Error('이번 시연 녹화 프로세스를 확인할 수 없습니다.');
  recordingPid = pid;
  instrumenting = true;
  const output = await adb('shell', 'am', 'instrument', '-w', '-e', 'class', 'com.nurseflow.app.ui.AndroidRedesignDemoDeviceTest',
    '-e', 'androidRedesignE2e', 'true',
    'com.nurseflow.app.test/com.nurseflow.app.test.IsolatedSessionTestRunner');
  instrumenting = false;
  console.log(output);
  await writeFile(path.join(out, 'instrumentation.txt'), output.trimEnd() + '\n');
  await finishRecording();
  await adb('pull', '/sdcard/Android/data/com.nurseflow.app/files/android-redesign/.', out);
  await adb('pull', remoteVideo, path.join(out, 'android-redesign.mp4'));
  const passed = /OK \(2 tests\)/.test(output) && !/FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed/.test(output);
  await writeFile(path.join(out, 'result.json'), JSON.stringify({ recordedAt: new Date().toISOString(),
    scope: 'android-on-device-demo-main-activity', passed, expectedTests: 2,
    testsRun: Number(output.match(/Tests run: (\d+)/)?.[1] ?? output.match(/OK \((\d+) tests\)/)?.[1] ?? 0),
    failures: Number(output.match(/Failures: (\d+)/)?.[1] ?? 0),
    checkpoints: (await readdir(out)).filter(name => /^\d\d[a-z]?-.*\.png$/.test(name)).sort(),
    realServer: false, realKakao: false }, null, 2) + '\n');
  if (!passed) throw new Error('디자인 시연 기기 검사 실패. instrumentation.txt와 failure 캡처를 확인하세요.');
  console.log('Android 디자인 시연·기기 검사 2개 통과, PNG·MP4 수집 완료');
} finally { await ending.close(); ending.dispose(); }
