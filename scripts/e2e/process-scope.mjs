import { spawn, execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { setTimeout as delay } from 'node:timers/promises';

/** Own only children created by this invocation, including their Windows descendants. */
export function processScope() {
  const children = new Set(), resources = new Set();
  const controller = new AbortController();
  let stopped;
  function own(child) {
    children.add(child);
    child.once('close', () => children.delete(child));
    return child;
  }
  async function stopChild(child) {
    if (child.exitCode !== null || child.signalCode !== null || !child.pid) return;
    const closed = new Promise(resolve => child.once('close', resolve));
    if (process.platform === 'win32') {
      await promisify(execFile)('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { windowsHide: true }).catch(() => {});
    } else child.kill('SIGTERM');
    await Promise.race([closed, delay(3000, undefined, { ref: false })]);
    if (child.exitCode === null && child.signalCode === null) { child.kill('SIGKILL'); await closed; }
  }
  return {
    signal: controller.signal,
    spawn(command, args, options) { controller.signal.throwIfAborted(); return own(spawn(command, args, options)); },
    async execFile(command, args, options) {
      controller.signal.throwIfAborted();
      const pending = promisify(execFile)(command, args, options);
      own(pending.child);
      return pending;
    },
    defer(cleanup) { resources.add(cleanup); return () => resources.delete(cleanup); },
    stopChild,
    stop() {
      if (stopped) return stopped;
      controller.abort(new Error('검사가 취소됐습니다.'));
      stopped = (async () => {
        await Promise.allSettled([...resources].map(fn => fn()));
        await Promise.allSettled([...children].map(stopChild));
      })();
      return stopped;
    },
  };
}

/** Keep asynchronous cleanup alive on Ctrl+C; reuse it from the ordinary finally path. */
export function onTermination(cleanup) {
  let pending;
  const close = () => pending ??= Promise.resolve().then(cleanup);
  const handlers = new Map(['SIGINT', 'SIGTERM'].map(signal => [signal, () => {
    void close().then(() => process.exit(signal === 'SIGINT' ? 130 : 143), () => process.exit(1));
  }]));
  for (const [signal, handler] of handlers) process.once(signal, handler);
  return { close, dispose() { for (const [signal, handler] of handlers) process.removeListener(signal, handler); } };
}
