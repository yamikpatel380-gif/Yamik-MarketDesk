package com.marketdesk.pos;

import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;
import android.provider.MediaStore;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.io.IOException;

final class Output {
    private final MainActivity a;

    Output(MainActivity activity) { a = activity; }

    void download(File file) {
        if (Build.VERSION.SDK_INT < 29) {
            a.saveFile("image/png", file.getName(), uri -> save(file, uri));
            return;
        }
        a.run(() -> {
            ContentValues data = new ContentValues();
            data.put(MediaStore.Images.Media.DISPLAY_NAME, file.getName());
            data.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            data.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MarketDesk");
            data.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri uri = a.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, data);
            if (uri == null) throw new IOException("MediaStore could not create a file.");
            try {
                copy(file, uri);
                data.clear();
                data.put(MediaStore.Images.Media.IS_PENDING, 0);
                a.getContentResolver().update(uri, data, null, null);
            } catch (Exception error) {
                a.getContentResolver().delete(uri, null, null);
                throw error;
            }
            return true;
        }, done -> a.inform("Image saved to Pictures/MarketDesk."));
    }

    void downloadPdf(File file) {
        String name = file.getName().replaceFirst("[.]png$", ".pdf");
        a.saveFile("application/pdf", name, uri -> a.run(() -> {
            PrintAttributes attributes = new PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                    .setResolution(new PrintAttributes.Resolution("pdf", "PDF", 300, 300))
                    .setMinMargins(new PrintAttributes.Margins(250, 250, 250, 250))
                    .build();
            try (OutputStream out = a.getContentResolver().openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("Could not open the export file.");
                PngPrinter printer = new PngPrinter(file);
                printer.measure(attributes);
                printer.write(out, new PageRange[]{PageRange.ALL_PAGES}, new CancellationSignal());
            }
            return true;
        }, done -> a.inform("PDF saved.")));
    }

    private void save(File file, Uri uri) {
        a.run(() -> { copy(file, uri); return true; }, done -> a.inform("Image saved."));
    }

    private void copy(File file, Uri uri) throws IOException {
        try (FileInputStream input = new FileInputStream(file); OutputStream output = a.getContentResolver().openOutputStream(uri, "w")) {
            if (output == null) throw new IOException("Could not open the export file.");
            byte[] buffer = new byte[32768];
            int size;
            while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
        }
    }

    void share(File file, String phone, boolean whatsapp) {
        Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".files", file);
        Intent send = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(file.getName(), uri));
        if (whatsapp) {
            String digits = phone.replaceAll("[^0-9]", "");
            if (digits.length() == 10 && a.currency().equals("INR") && !phone.startsWith("+")) digits = "91" + digits;
            if (digits.length() >= 10 && digits.length() <= 15) send.putExtra("jid", digits + "@s.whatsapp.net");
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                send.setPackage(pkg);
                if (send.resolveActivity(a.getPackageManager()) != null) {
                    a.startActivity(send);
                    return;
                }
            }
            a.inform("WhatsApp is unavailable. Choose another sharing app.");
            send.setPackage(null);
        }
        a.startActivity(Intent.createChooser(send, a.t("Share image")));
    }

    void print(File file) {
        PrintManager service = (PrintManager) a.getSystemService(android.content.Context.PRINT_SERVICE);
        if (service == null) { a.inform("Printing is unavailable."); return; }
        service.print(file.getName(), new PngPrinter(file), new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
    }

    private final class PngPrinter extends PrintDocumentAdapter {
        final File source;
        PrintAttributes attributes;
        int imageWidth, imageHeight, segment, count;
        PngPrinter(File source) { this.source = source; }

        @Override public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes, CancellationSignal cancel,
                                       LayoutResultCallback callback, Bundle extras) {
            if (cancel.isCanceled()) { callback.onLayoutCancelled(); return; }
            try {
                measure(newAttributes);
                callback.onLayoutFinished(new PrintDocumentInfo.Builder(source.getName())
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build(),
                        !newAttributes.equals(oldAttributes));
            } catch (IOException error) { callback.onLayoutFailed(error.getMessage()); }
        }

        private void measure(PrintAttributes pageAttributes) throws IOException {
            attributes = pageAttributes;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
            imageWidth = bounds.outWidth;
            imageHeight = bounds.outHeight;
            if (imageWidth <= 0 || imageHeight <= 0) throw new IOException("Image unavailable.");
            PrintedPdfDocument document = new PrintedPdfDocument(a, attributes);
            try {
                Rect area = document.getPageContentRect();
                segment = Math.max(1, Math.round((float) area.height() * imageWidth / area.width()));
            } finally { document.close(); }
            count = (imageHeight + segment - 1) / segment;
        }

        @Override public void onWrite(PageRange[] requested, ParcelFileDescriptor destination, CancellationSignal cancel, WriteResultCallback callback) {
            a.worker.execute(() -> {
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
                    PageRange[] written = write(out, requested, cancel);
                    if (cancel.isCanceled()) callback.onWriteCancelled();
                    else callback.onWriteFinished(written);
                } catch (Exception error) { callback.onWriteFailed("Could not print the image."); }
            });
        }

        private PageRange[] write(OutputStream out, PageRange[] requested, CancellationSignal cancel)
                throws IOException {
            PrintedPdfDocument pdf = new PrintedPdfDocument(a, attributes);
            try {
                BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(source.getAbsolutePath(), false);
                java.util.ArrayList<PageRange> written = new java.util.ArrayList<>();
                try {
                    for (int pageIndex = 0; pageIndex < count; pageIndex++) {
                        if (cancel.isCanceled()) return new PageRange[0];
                        boolean included = false;
                        for (PageRange range : requested) if (range.getStart() <= pageIndex && pageIndex <= range.getEnd()) included = true;
                        if (!included) continue;
                        int top = pageIndex * segment, bottom = Math.min(imageHeight, top + segment);
                        Bitmap bitmap = decoder.decodeRegion(new Rect(0, top, imageWidth, bottom), new BitmapFactory.Options());
                        PdfDocument.Page page = pdf.startPage(pageIndex + 1);
                        Rect area = page.getInfo().getContentRect();
                        int pixels = Math.round((float) bitmap.getHeight() * area.width() / imageWidth);
                        page.getCanvas().drawBitmap(bitmap, null, new Rect(0, 0, area.width(), pixels), new Paint(Paint.FILTER_BITMAP_FLAG));
                        pdf.finishPage(page);
                        written.add(new PageRange(pageIndex, pageIndex));
                    }
                    pdf.writeTo(out);
                    return written.toArray(new PageRange[0]);
                } finally { decoder.recycle(); }
            } finally { pdf.close(); }
        }
    }
}
