import Foundation

/// 头像和其他独立图片上传复用统一压缩结果与对象存储传输。
final class UserImageUploader {
    private let uploader: StorageObjectUploader

    init(environment: APIEnvironment) { uploader = StorageObjectUploader(environment: environment) }

    func upload(_ image: CompressedUserImage, ticket: StorageUploadTicket) async throws {
        let asset = StorageAsset(fileName: image.fileName, mimeType: image.mimeType, size: image.data.count, body: .data(image.data))
        do { try await uploader.upload(asset, ticket: ticket) }
        catch is StorageUploadError { throw APIError.imageUpload }
    }
}
