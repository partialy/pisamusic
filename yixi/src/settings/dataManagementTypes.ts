export type LibraryBackupCounts = { songs:number; favoritePlaylists:number; playlists:number; tracks:number };
export type LibraryBackupPreview = LibraryBackupCounts & { confirmationId:string; identityRevision:number; createdAt:string };
export type LibraryRestoreResult = { songs:number; favoritePlaylists:number; playlists:number; tracks:number };
export type StorageCategory = "media"|"request"|"image"|"lyric"|"logs"|"database";
export type StorageItem = { id:StorageCategory; bytes:number; clearable:boolean; estimated:boolean; description:string };
export type StorageSnapshot = { items:StorageItem[]; identityRevision:number };
