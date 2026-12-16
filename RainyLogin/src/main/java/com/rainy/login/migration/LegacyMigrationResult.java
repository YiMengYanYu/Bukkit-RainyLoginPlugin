package com.rainy.login.migration;

import java.nio.file.Path;
import java.util.List;

public record LegacyMigrationResult(
        int accountsInserted,
        int whitelistEntries,
        int locationsUpdated,
        Path backupDirectory,
        List<String> warnings
) {

    public static LegacyMigrationResult empty() {
        return new LegacyMigrationResult(0, 0, 0, null, List.of());
    }

    public boolean migratedAnyFile() {
        return backupDirectory != null;
    }
}
