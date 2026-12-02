package com.xrc.printer;

import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes;
import android.print.PrinterCapabilitiesInfo;
import android.print.PrinterId;
import android.print.PrinterInfo;
import android.printservice.PrintJob;
import android.printservice.PrintService;
import android.printservice.PrinterDiscoverySession;

import com.xrc.printer.core.Printing;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Makes saved printers show up in Android's Print menu (Chrome, Gallery, Docs…). */
public class WifiPrintService extends PrintService {
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected PrinterDiscoverySession onCreatePrinterDiscoverySession() {
        return new PrinterDiscoverySession() {
            @Override
            public void onStartPrinterDiscovery(List<PrinterId> priority) {
                List<PrinterInfo> list = new ArrayList<>();
                for (Model.Printer p : Model.printers(WifiPrintService.this)) {
                    PrinterId id = generatePrinterId(p.uri);
                    list.add(new PrinterInfo.Builder(id, p.name, PrinterInfo.STATUS_IDLE)
                            .setDescription(p.isDirect() ? "Wi-Fi Direct" : "Wi-Fi")
                            .build());
                }
                addPrinters(list);
            }

            @Override
            public void onStopPrinterDiscovery() {
            }

            @Override
            public void onValidatePrinters(List<PrinterId> ids) {
            }

            @Override
            public void onStartPrinterStateTracking(PrinterId id) {
                Model.Printer p = Model.byUri(WifiPrintService.this, id.getLocalId());
                if (p == null) return;
                PrinterCapabilitiesInfo caps = new PrinterCapabilitiesInfo.Builder(id)
                        .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                        .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
                        .addMediaSize(PrintAttributes.MediaSize.NA_LEGAL, false)
                        .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                        .addMediaSize(PrintAttributes.MediaSize.ISO_A6, false)
                        .addMediaSize(PrintAttributes.MediaSize.NA_INDEX_4X6, false)
                        .addMediaSize(PrintAttributes.MediaSize.NA_INDEX_5X8, false)
                        .addResolution(new PrintAttributes.Resolution("300", "300 dpi", 300, 300), true)
                        .setColorModes(PrintAttributes.COLOR_MODE_COLOR | PrintAttributes.COLOR_MODE_MONOCHROME,
                                PrintAttributes.COLOR_MODE_COLOR)
                        .setMinMargins(new PrintAttributes.Margins(118, 118, 118, 118)) // 3 mm
                        .build();
                List<PrinterInfo> one = new ArrayList<>();
                one.add(new PrinterInfo.Builder(id, p.name, PrinterInfo.STATUS_IDLE).setCapabilities(caps).build());
                addPrinters(one);
            }

            @Override
            public void onStopPrinterStateTracking(PrinterId id) {
            }

            @Override
            public void onDestroy() {
            }
        };
    }

    @Override
    protected void onRequestCancelPrintJob(PrintJob job) {
        job.cancel();
    }

    @Override
    protected void onPrintJobQueued(final PrintJob job) {
        job.start();
        final Model.Printer printer = Model.byUri(this, job.getInfo().getPrinterId().getLocalId());
        if (printer == null) {
            job.fail("Printer not found. Open Wi-Fi Printer and add it again.");
            return;
        }
        if (printer.ssid != null && !Finder.directActive()) {
            job.fail("Open Wi-Fi Printer and print once from the app to connect Wi-Fi Direct.");
            return;
        }
        PrintAttributes a = job.getInfo().getAttributes();
        PrintAttributes.MediaSize ms = a.getMediaSize();
        float wMm = ms == null ? 210 : ms.getWidthMils() * 0.0254f;
        float hMm = ms == null ? 297 : ms.getHeightMils() * 0.0254f;
        final Model.Paper paper = Model.paperFor(wMm, hMm);
        final Model.Driver d = Model.currentDriver(this);
        final Printing.Options o = new Printing.Options();
        d.apply(o);
        o.media = paper.keyword;
        o.widthMm = paper.wMm;
        o.heightMm = paper.hMm;
        o.color = a.getColorMode() != PrintAttributes.COLOR_MODE_MONOCHROME;
        o.copies = Math.max(1, job.getInfo().getCopies());
        o.jobName = job.getInfo().getLabel();
        final ParcelFileDescriptor data = job.getDocument().getData();

        new Thread(new Runnable() {
            @Override
            public void run() {
                Docs.Pdf doc = null;
                File f = new File(getCacheDir(), "service-" + System.currentTimeMillis() + ".pdf");
                try {
                    try (InputStream in = new FileInputStream(data.getFileDescriptor());
                         OutputStream out = new FileOutputStream(f)) {
                        byte[] b = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    }
                    data.close();
                    // Android already laid the pages out with margins, so draw edge to edge.
                    doc = new Docs.Pdf(f, 0, paper.wMm);
                    Jobs.run(WifiPrintService.this, printer, d, o, doc, new Printing.Progress() {
                        @Override
                        public void update(String m) {
                        }
                    });
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            job.complete();
                        }
                    });
                } catch (final Throwable e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            job.fail(e.getMessage() == null ? e.toString() : e.getMessage());
                        }
                    });
                } finally {
                    if (doc != null) doc.close();
                    f.delete();
                }
            }
        }).start();
    }
}
