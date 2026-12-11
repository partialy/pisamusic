import { performance } from "node:perf_hooks";

export type StartupStep = <T>(name: string, work: () => T) => T;

const prefix = "[bootstrap-server]";
const activeSteps = new Set<symbol>();
const slowStepIntervalMs = 5_000;

function beginStep(name: string) {
  const key = Symbol(name);
  const startedAt = performance.now();
  const elapsed = () => Math.round(performance.now() - startedAt);
  activeSteps.add(key);
  console.info(`${prefix} 开始 ${name}`);
  const timer = setInterval(() => {
    if (Array.from(activeSteps).at(-1) === key) {
      console.warn(`${prefix} 仍在执行 ${name}，已耗时 ${elapsed()} ms`);
    }
  }, slowStepIntervalMs);
  timer.unref();
  return (status: "完成" | "失败" = "完成") => {
    clearInterval(timer);
    activeSteps.delete(key);
    const message = `${prefix} ${status} ${name}（${elapsed()} ms）`;
    if (status === "失败") console.error(message);
    else console.info(message);
  };
}

// 入口先导入本模块，依赖加载期间也能看到进度。
export const finishLoadingServer = beginStep("加载服务模块和注册路由");

export const startupStep: StartupStep = (name, work) => {
  const finish = beginStep(name);
  try {
    const result = work();
    if (result instanceof Promise) {
      void result.then(() => finish(), () => finish("失败"));
    } else {
      finish();
    }
    return result;
  } catch (error) {
    finish("失败");
    throw error;
  }
};
