import { ipcMain, type BrowserWindow, type IpcMainInvokeEvent } from "electron";
import type { QaListQuery, QaPageQuery, QaPostCommentInput, QaSubmitQuestionInput } from "../../src/types/qa";
import {
  getMyQaQuestionDetail,
  getMyQaQuestions,
  getQaCommentReplies,
  getQaItemComments,
  getQaItemDetail,
  getQaPublicList,
  postQaComment,
  submitQaQuestion,
} from "../system/qaClient";

function assertMainWindowFrame(event: IpcMainInvokeEvent, getMainWindow: () => BrowserWindow | null) {
  if (event.sender !== getMainWindow()?.webContents || event.senderFrame !== event.sender.mainFrame) {
    throw new Error("仅允许主窗口调用问答接口");
  }
}

export function setupQaIpc(getMainWindow: () => BrowserWindow | null) {
  ipcMain.handle("qa:list", (event, query?: QaListQuery) => {
    assertMainWindowFrame(event, getMainWindow);
    return getQaPublicList(query ?? {});
  });

  ipcMain.handle("qa:detail", (event, id: string) => {
    assertMainWindowFrame(event, getMainWindow);
    return getQaItemDetail(id);
  });

  ipcMain.handle("qa:comments", (event, payload: { id: string; offset?: number; limit?: number }) => {
    assertMainWindowFrame(event, getMainWindow);
    return getQaItemComments(payload?.id ?? "", { offset: payload?.offset, limit: payload?.limit });
  });

  ipcMain.handle("qa:replies", (event, payload: { commentId: string; offset?: number; limit?: number }) => {
    assertMainWindowFrame(event, getMainWindow);
    return getQaCommentReplies(payload?.commentId ?? "", { offset: payload?.offset, limit: payload?.limit });
  });

  ipcMain.handle("qa:submit-question", (event, payload: QaSubmitQuestionInput) => {
    assertMainWindowFrame(event, getMainWindow);
    return submitQaQuestion(payload);
  });

  ipcMain.handle("qa:my-questions", (event, query?: QaPageQuery) => {
    assertMainWindowFrame(event, getMainWindow);
    return getMyQaQuestions(query ?? {});
  });

  ipcMain.handle("qa:my-question-detail", (event, id: string) => {
    assertMainWindowFrame(event, getMainWindow);
    return getMyQaQuestionDetail(id);
  });

  ipcMain.handle("qa:post-comment", (event, payload: { id: string; input: QaPostCommentInput }) => {
    assertMainWindowFrame(event, getMainWindow);
    return postQaComment(payload?.id ?? "", payload?.input);
  });
}
