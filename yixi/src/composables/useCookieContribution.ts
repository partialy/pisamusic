import { useRouter } from "vue-router";
import type { CookieSource } from "@/utils/api/cookieMusicAPI";

/** 旧入口只负责跳转；授权不再读取本机个人 Cookie。 */
export function useCookieContribution() {
  const router = useRouter();
  return { confirmContribution: (_source: CookieSource) => { void router.push("/credential-contribution"); } };
}
