import { getDesktopDeviceClientId } from "../../system/systemClient";
import { md5 } from "./protocol";
import { configureNativeDevice } from "./client";

/** Derive a source-local device identifier without exposing the installation ID. */
export function prepareNativeDevice() {
  const id = getDesktopDeviceClientId();
  if (id) configureNativeDevice(md5("pisa-music-native-v1|" + id));
}
