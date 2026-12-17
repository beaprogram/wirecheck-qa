package com.wirecheck;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Writes one settlement file for each business date after its cutoff. An existing file is never changed. */
@Component
class SettlementJob {
    private static final Logger LOG = LoggerFactory.getLogger(SettlementJob.class);
    private static final String FILE_NAME = "WIRESETL\\.D[0-9]{8}\\.dat";
    private final WireStore store;
    private final BusinessCalendar calendar;
    private final Clock clock;
    private final Path directory;

    SettlementJob(WireStore store, BusinessCalendar calendar, Clock clock,
                  @Value("${wirecheck.settlement.directory}") Path directory) {
        this.store = store;
        this.calendar = calendar;
        this.clock = clock;
        this.directory = directory;
    }

    /** Also writes the dates that earlier runs missed, so no settlement or return is left out of the files. */
    @Scheduled(cron = "${wirecheck.settlement.cron}", zone = "America/Halifax")
    synchronized void writeDueFiles() throws IOException {
        LocalDate closed = calendar.lastClosedDate(clock.instant());
        LocalDate date = lastWritten().map(calendar::nextBusinessDay)
                .or(() -> store.firstSettlement().map(calendar::valueDate)).orElse(closed);
        for (; !date.isAfter(closed); date = calendar.nextBusinessDay(date)) {
            write(date);
        }
    }

    synchronized Path write(LocalDate date) throws IOException {
        Instant now = clock.instant();
        if (!calendar.isBusinessDay(date) || date.isAfter(calendar.lastClosedDate(now))) {
            throw new IllegalArgumentException(date + " is not a closed business date.");
        }
        Path file = directory.resolve("WIRESETL.D" + DateTimeFormatter.BASIC_ISO_DATE.format(date) + ".dat");
        if (Files.exists(file)) {
            return file;
        }
        Instant from = calendar.cutoff(calendar.previousBusinessDay(date));
        Instant to = calendar.cutoff(date);
        // Both lists come from the audit events of the period, so the content does not depend on when the job runs.
        List<SettlementFile.Movement> settlements = store.movements(WireStatus.SETTLED, from, to);
        List<SettlementFile.Movement> returns = store.movements(WireStatus.RETURNED, from, to);
        Files.createDirectories(directory);
        // Readers never see a partial file because it gets its final name only when it is complete.
        Path partial = directory.resolve(file.getFileName() + ".partial");
        Files.write(partial, SettlementFile.write(date, now, settlements, returns, calendar::valueDate));
        Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE);
        LOG.info("Wrote settlement file {} with {} details and {} returns", file.getFileName(), settlements.size(), returns.size());
        return file;
    }

    /** Lists the files, newest first. */
    List<FileEntry> files() throws IOException {
        var entries = new ArrayList<FileEntry>();
        for (Path file : paths()) {
            String name = file.getFileName().toString();
            entries.add(new FileEntry(name, LocalDate.parse(name.substring(10, 18), DateTimeFormatter.BASIC_ISO_DATE), Files.size(file)));
        }
        entries.sort(Comparator.comparing(FileEntry::businessDate).reversed());
        return entries;
    }

    /** Only the demo reset deletes files, because it also deletes the wires in them. */
    synchronized void deleteFiles() throws IOException {
        for (Path file : paths()) {
            Files.deleteIfExists(file);
        }
    }

    private List<Path> paths() throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (var files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().matches(FILE_NAME)).toList();
        }
    }

    private Optional<LocalDate> lastWritten() throws IOException {
        return files().stream().findFirst().map(FileEntry::businessDate);
    }

    public record FileEntry(String name, LocalDate businessDate, long bytes) {}
}
