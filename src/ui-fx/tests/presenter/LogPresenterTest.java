package presenter;

import processor.LogProcessor;
import service.LogFileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LogPresenterTest {
    
    @Mock
    private LogFileService mockFileService;
    
    @Mock
    private LogProcessor mockSummaryProcessor;
    
    @Mock
    private LogProcessor mockDetailProcessor;
    
    @Mock
    private LogProcessor mockDelayProcessor;
    
    private LogPresenter presenter;
    
    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        presenter = new LogPresenter(
            mockFileService,
            mockSummaryProcessor,
            mockDetailProcessor,
            mockDelayProcessor
        );
    }
    
    @Test
    void loadLog_validFile_returnsFilteredData() throws IOException {
        List<String> allLines = Arrays.asList("Line 1", "Line 2", "Line 3");
        List<String> summaryLines = Collections.singletonList("Summary");
        List<String> detailLines = Collections.singletonList("Detail");
        List<String> delayLines = Collections.singletonList("Delay");
        
        when(mockFileService.readLogFile(any(Path.class))).thenReturn(allLines);
        when(mockSummaryProcessor.process(allLines)).thenReturn(summaryLines);
        when(mockDetailProcessor.process(allLines)).thenReturn(detailLines);
        when(mockDelayProcessor.process(allLines)).thenReturn(delayLines);
        
        LogPresenter.LogData result = presenter.loadLog("test.log");
        
        assertFalse(result.hasError());
        assertEquals(summaryLines, result.summaryLines);
        assertEquals(detailLines, result.detailLines);
        assertEquals(delayLines, result.delayLines);
        
        verify(mockFileService).readLogFile(any(Path.class));
        verify(mockSummaryProcessor).process(allLines);
        verify(mockDetailProcessor).process(allLines);
        verify(mockDelayProcessor).process(allLines);
    }
    
    @Test
    void loadLog_validTabRowContent_parsesEvidenceRows() throws IOException {
        List<String> allLines = Arrays.asList(
            "FRAME\tFrameNo=1\tTimestamp=2026-01-01T00:00:00Z\tLen=100",
            "NETWORK\tSrcIP=10.0.0.1\tDstIP=10.0.0.2",
            "TRANSPORT\tSrcPort=1234\tDstPort=80\tProto=TCP",
            "APP\tAppProto=HTTP\tFirstLine=GET /",
            "----"
        );

        when(mockFileService.readLogFile(any(Path.class))).thenReturn(allLines);
        when(mockSummaryProcessor.process(allLines)).thenReturn(Collections.emptyList());
        when(mockDetailProcessor.process(allLines)).thenReturn(Collections.emptyList());
        when(mockDelayProcessor.process(allLines)).thenReturn(Collections.emptyList());

        LogPresenter.LogData result = presenter.loadLog("test.log");

        assertFalse(result.hasError());
        assertEquals(1, result.evidenceRows.size());
        assertEquals("10.0.0.1", result.evidenceRows.get(0).srcIp());
        assertEquals(80, result.evidenceRows.get(0).dstPort());
    }

    @Test
    void loadLog_evidenceRows_captureIdMatchesFileNameUsedByEvidenceSession() throws IOException {
        // PacketLogViewer opens the EvidenceSession with new File(path).getName() as the captureId, and
        // Ask/Stats then query the store by that same captureId. The rows parsed here must carry the same
        // value or every query against them returns nothing.
        List<String> allLines = Arrays.asList(
            "FRAME\tFrameNo=1\tTimestamp=2026-01-01T00:00:00Z\tLen=100",
            "NETWORK\tSrcIP=10.0.0.1\tDstIP=10.0.0.2",
            "TRANSPORT\tSrcPort=1234\tDstPort=80\tProto=TCP",
            "APP\tAppProto=HTTP\tFirstLine=GET /",
            "----"
        );

        when(mockFileService.readLogFile(any(Path.class))).thenReturn(allLines);
        when(mockSummaryProcessor.process(allLines)).thenReturn(Collections.emptyList());
        when(mockDetailProcessor.process(allLines)).thenReturn(Collections.emptyList());
        when(mockDelayProcessor.process(allLines)).thenReturn(Collections.emptyList());

        LogPresenter.LogData result = presenter.loadLog("some/dir/capture_007.txt");

        assertFalse(result.hasError());
        assertEquals(1, result.evidenceRows.size());
        assertEquals("capture_007.txt", result.evidenceRows.get(0).captureId());
    }

    @Test
    void loadLog_fileNotFound_keepsThrowable() throws IOException {
        when(mockFileService.readLogFile(any(Path.class)))
            .thenThrow(new NoSuchFileException("nonexistent.log"));

        LogPresenter.LogData result = presenter.loadLog("nonexistent.log");

        assertTrue(result.hasError());
        assertNotNull(result.error);
        assertInstanceOf(NoSuchFileException.class, result.error);
    }

    @Test
    void loadLog_oneGarbageBlock_countsSkippedBlock() throws IOException {
        List<String> allLines = Arrays.asList(
            "GARBAGE\tFoo=Bar",
            "----",
            "FRAME\tFrameNo=1\tTimestamp=2026-01-01T00:00:00Z\tLen=100",
            "NETWORK\tSrcIP=10.0.0.1\tDstIP=10.0.0.2",
            "TRANSPORT\tSrcPort=1234\tDstPort=80\tProto=TCP",
            "APP\tAppProto=HTTP\tFirstLine=GET /",
            "----"
        );

        when(mockFileService.readLogFile(any(Path.class))).thenReturn(allLines);
        when(mockSummaryProcessor.process(allLines)).thenReturn(Collections.emptyList());
        when(mockDetailProcessor.process(allLines)).thenReturn(Collections.emptyList());
        when(mockDelayProcessor.process(allLines)).thenReturn(Collections.emptyList());

        LogPresenter.LogData result = presenter.loadLog("test.log");

        assertFalse(result.hasError());
        assertEquals(1, result.skippedBlocks);
        assertEquals(1, result.evidenceRows.size());
    }
}
