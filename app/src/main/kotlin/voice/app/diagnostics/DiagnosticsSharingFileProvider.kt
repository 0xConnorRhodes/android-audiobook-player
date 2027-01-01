package voice.app.diagnostics

import androidx.core.content.FileProvider

/**
 * The diagnostics share provider. A distinct subclass on purpose: two
 * manifest providers may not share one ContentProvider class. With
 * both the cover and the diagnostics provider declared as plain
 * androidx FileProvider, Android 15 resolves an acquire of the
 * diagnostics authority against the cover provider's record, and the
 * share sheet logs "Failed to get type ... does not match" for the
 * preview it cannot read.
 */
public class DiagnosticsSharingFileProvider : FileProvider()
