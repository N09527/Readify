import Combine
import Foundation

/// Owns the cloud library list behind the shelf. The list is replaced when the settings point at another library.
/// Every retrieval and deletion goes through `CloudLibraryModel`, as on the sync page.
@MainActor
final class ShelfCloudLibrary: ObservableObject {
    @Published private(set) var model: CloudLibraryModel

    private let repository: AppRepository
    private let manager: CloudSyncManager
    private var identity: [String]

    init(repository: AppRepository, manager: CloudSyncManager? = nil) {
        self.repository = repository
        let manager = manager ?? CloudSyncManager(repository: repository)
        self.manager = manager
        identity = cloudLibraryIdentity(repository.loadCloudSyncConfig())
        model = Self.makeModel(repository: repository, manager: manager)
    }

    /// Returns whether `config` points at another library, which leaves the list unread.
    @discardableResult
    func use(_ config: CloudSyncConfig) -> Bool {
        let updated = cloudLibraryIdentity(config)
        guard updated != identity else { return false }
        identity = updated
        model = Self.makeModel(repository: repository, manager: manager)
        return true
    }

    /// For a refresh the user did not ask for. A quiet refresh keeps the last message, so it would leave an old error
    /// standing.
    func refreshInBackground() async {
        await model.refresh(quiet: !model.state.isError)
    }

    /// Reads the stored configuration for every action, because the model outlives changes to it.
    private static func makeModel(repository repo: AppRepository, manager: CloudSyncManager) -> CloudLibraryModel {
        CloudLibraryModel(
            list: {
                let config = repo.loadCloudSyncConfig()
                guard config.isActiveProviderConfigured else {
                    throw CloudSyncError("尚未完成 \(config.activeProvider.label) 連線設定")
                }
                return try await manager.listCloudOnlyBooks(config: config, onConfigUpdated: { _ in })
            },
            retrieve: { book in
                try await manager.retrieveCloudOnlyBook(
                    config: repo.loadCloudSyncConfig(), book: book, onConfigUpdated: { _ in }
                )
            },
            delete: { book in
                try await manager.deleteCloudOnlyBook(
                    config: repo.loadCloudSyncConfig(), book: book, onConfigUpdated: { _ in }
                )
            }
        )
    }
}
