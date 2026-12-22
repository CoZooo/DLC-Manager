package com.cozooo.dlc_manager.author;

import com.sun.javafx.iio.ImageFormatDescription;
import com.sun.javafx.iio.ImageFrame;
import com.sun.javafx.iio.ImageLoader;
import com.sun.javafx.iio.ImageLoaderFactory;
import com.sun.javafx.iio.common.ImageDescriptor;
import com.sun.javafx.iio.common.ImageLoaderImpl;
import com.sun.javafx.iio.java2d.J2DImageLoaderFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class DlcFxWebpLoader implements ImageLoaderFactory {
    private static final ImageDescriptor WEBP = new ImageDescriptor("WebP", new String[]{"webp"},
            new ImageFormatDescription.Signature[]{
                    new ImageFormatDescription.Signature("RIFF".getBytes(StandardCharsets.US_ASCII))
            }, new String[]{"webp"});

    @Override
    public ImageFormatDescription getFormatDescription() {
        return WEBP;
    }

    @Override
    public ImageLoader createImageLoader(InputStream input) throws IOException {
        ImageLoader decoder = J2DImageLoaderFactory.getInstance().createImageLoader(input);
        if (decoder == null) throw new IOException("Unsupported RIFF image");
        return new ImageLoaderImpl(WEBP) {
            @Override
            public ImageFrame load(int index, double width, double height, boolean preserveRatio, boolean smooth,
                                   float screenScale, float imageScale) throws IOException {
                ImageFrame frame = decoder.load(index, width, height, preserveRatio, smooth, screenScale, imageScale);
                if (frame != null) updateImageMetadata(frame.getMetadata());
                return frame;
            }

            @Override
            public void dispose() {
                decoder.dispose();
            }
        };
    }
}
