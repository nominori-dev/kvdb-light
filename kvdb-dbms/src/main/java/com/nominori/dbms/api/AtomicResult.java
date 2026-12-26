package com.nominori.dbms.api;

import java.util.List;

/**
 * Outcome of commands run as one transaction: either {@code failure}, in which case nothing was
 * changed, or one result per command.
 */
public record AtomicResult(CommandResult failure, List<CommandResult> results) {
}
