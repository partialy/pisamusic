import { ref } from "vue";
export const localMediaRevision = ref(0);
export function notifyLocalMediaChanged(){localMediaRevision.value++;}
