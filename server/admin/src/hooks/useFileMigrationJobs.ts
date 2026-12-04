import { useCallback, useEffect, useState } from "react";
import { getFileMigrationJob, listFileMigrations, type FileMigrationJob } from "../api/fileMigrations";

export function useFileMigrationJobs(offset: number, limit: number, jobId?: string, paused = false) {
  const [jobs, setJobs] = useState<FileMigrationJob[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [revision, setRevision] = useState(0);
  const refresh = useCallback(() => setRevision(previous => previous + 1), []);
  const replaceJob = useCallback((job: FileMigrationJob) => {
    setJobs(previous => previous.map(current => current.id === job.id ? job : current));
  }, []);

  useEffect(() => {
    if (paused) return;
    const controller = new AbortController();
    const { signal } = controller;
    let timer: number | undefined;
    setLoading(true);
    async function poll() {
      try {
        const result = jobId
          ? { list: [await getFileMigrationJob(jobId, signal)], total: 1 }
          : await listFileMigrations(offset, limit, signal);
        if (signal.aborted) return;
        setJobs(result.list);
        setTotal(result.total);
        setError("");
      } catch (cause) {
        if (!signal.aborted) setError(cause instanceof Error ? cause.message : "读取迁移记录失败");
      } finally {
        if (!signal.aborted) {
          setLoading(false);
          timer = window.setTimeout(() => void poll(), 3500);
        }
      }
    }
    void poll();
    return () => { controller.abort(); window.clearTimeout(timer); };
  }, [jobId, limit, offset, paused, revision]);

  return { jobs, total, loading, error, refresh, replaceJob };
}
