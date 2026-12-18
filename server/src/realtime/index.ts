import type { Server as HttpServer } from "node:http";
import { Server } from "socket.io";
import { socketAuthMiddleware } from "./middlewares/socketAuthMiddleware";
import { registerListenTogetherSocket } from "./listenTogether/listenTogetherSocket";
import { initListenTogetherPublisher } from "./listenTogether/listenTogetherPublisher";
import { IM_ADMIN_NAMESPACE, IM_NAMESPACE } from "./im/imEvents";
import { initImPublisher } from "./im/imPublisher";
import { registerImNamespace } from "./im/imSocket";
import { registerImAdminNamespace } from "./im/imAdminSocket";
import type { AuthedRealtimeSocket } from "./socketTypes";
import { isInstallationReady } from "../services/setupService";
import { isMaintenanceMode } from "../operations/maintenance";

export function initRealtimeServer(httpServer: HttpServer): Server {
  const io = new Server(httpServer, {
    cors: {
      origin: true,
      credentials: true,
    },
  });

  initListenTogetherPublisher(io);

  io.use(async (socket, next) => {
    if (isMaintenanceMode()) return next(new Error("SERVICE_UNAVAILABLE"));
    try {
      if (!await isInstallationReady()) return next(new Error("SETUP_REQUIRED"));
      next();
    } catch { next(new Error("SERVICE_UNAVAILABLE")); }
  });
  io.use(socketAuthMiddleware);
  io.on("connection", (socket) => {
    registerListenTogetherSocket(io, socket as AuthedRealtimeSocket);
  });

  // 独立 IM Namespace（/im 与 /im-admin），绝不共享一起听房间或隐式继承根中间件
  const imNsp = io.of(IM_NAMESPACE);
  const imAdminNsp = io.of(IM_ADMIN_NAMESPACE);
  initImPublisher(imNsp, imAdminNsp);
  registerImNamespace(imNsp);
  registerImAdminNamespace(imAdminNsp);

  return io;
}
