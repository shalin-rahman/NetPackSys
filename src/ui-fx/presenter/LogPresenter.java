package presenter;

import core.evidence.PacketEvidence;
import core.evidence.TabRowLogImporter;
import processor.LogProcessor;
import service.LogFileService;

import java.io.File;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

public class LogPresenter {
    
    private final LogFileService fileService;
    private final LogProcessor<String> summaryProcessor;
    private final LogProcessor<String> detailProcessor;
    private final LogProcessor<String> delayProcessor;
    private final LogProcessor<model.PacketRecord> tableProcessor;
    
    public LogPresenter(LogFileService fileService, 
                       LogProcessor<String> summaryProcessor,
                       LogProcessor<String> detailProcessor,
                       LogProcessor<String> delayProcessor) {
        this.fileService = fileService;
        this.summaryProcessor = summaryProcessor;
        this.detailProcessor = detailProcessor;
        this.delayProcessor = delayProcessor;
        this.tableProcessor = new processor.TableLogProcessor();
    }
    
    public LogData loadLog(String filePath) {
        long start = System.currentTimeMillis();
        try {
            List<String> allLines = fileService.readLogFile(Path.of(filePath));

            List<String> summaryLines = summaryProcessor.process(allLines);
            List<String> detailLines = detailProcessor.process(allLines);
            List<String> delayLines = delayProcessor.process(allLines);
            List<model.PacketRecord> records = tableProcessor.process(allLines);
            String captureId = new File(filePath).getName();
            TabRowLogImporter.Result result = new TabRowLogImporter().parse(captureId, allLines);
            long millis = System.currentTimeMillis() - start;

            return new LogData(summaryLines, detailLines, delayLines, records,
                    result.rows(), result.skippedBlocks(), millis);

        } catch (Exception e) {
            return LogData.error(e);
        }
    }

    public static class LogData {
        public final List<String> summaryLines;
        public final List<String> detailLines;
        public final List<String> delayLines;
        public final List<model.PacketRecord> records;
        public final List<PacketEvidence> evidenceRows;
        public final int skippedBlocks;
        public final long loadMillis;
        public final Throwable error;

        public LogData(List<String> summary, List<String> detail, List<String> delay,
                        List<model.PacketRecord> records, List<PacketEvidence> evidenceRows,
                        int skippedBlocks, long loadMillis) {
            this.summaryLines = summary;
            this.detailLines = detail;
            this.delayLines = delay;
            this.records = records;
            this.evidenceRows = evidenceRows;
            this.skippedBlocks = skippedBlocks;
            this.loadMillis = loadMillis;
            this.error = null;
        }

        private LogData(Throwable error) {
            this.summaryLines = Collections.emptyList();
            this.detailLines = Collections.emptyList();
            this.delayLines = Collections.emptyList();
            this.records = Collections.emptyList();
            this.evidenceRows = Collections.emptyList();
            this.skippedBlocks = 0;
            this.loadMillis = 0;
            this.error = error;
        }

        public static LogData error(Throwable error) {
            return new LogData(error);
        }

        public boolean hasError() {
            return error != null;
        }
    }
}
