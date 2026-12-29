package pl.dido.image.zx;

import java.awt.image.BufferedImage;
import java.util.Arrays;

import pl.dido.image.renderer.AbstractRenderer;
import pl.dido.image.utils.AttributeClashOptimizer;
import pl.dido.image.utils.Config;
import pl.dido.image.utils.Gfx;

public class ZXRenderer extends AbstractRenderer {

	// ZX spectrum palette
	private final static int colors[] = new int[] { 0x000000, 0x000000, 0x0000D7, 0x0000FF, 0xD70000, 0xFF0000,
			0xD700D7, 0xFF00FF, 0x00D700, 0x00FF00, 0x00D7D7, 0x00FFFF, 0xD7D700, 0xFFFF00, 0xD7D7D7, 0xFFFFFF };

	protected int attribs[] = new int[768];
	protected int bitmap[] = new int[32 * 192];

	protected float coefficients[];

	public ZXRenderer(final BufferedImage image, final ZXConfig config) {
		super(image, config);
		palette = new int[16][3];
	}

	@Override
	protected void setupPalette() {
		for (int i = 0; i < colors.length; i++) {
			palette[i][0] = (colors[i] & 0x0000ff); // blue
			palette[i][1] = (colors[i] & 0x00ff00) >> 8; // green
			palette[i][2] = (colors[i] & 0xff0000) >> 16; // red
		}

		super.setupPalette();
	}

	@Override
	protected void imagePostproces() {
		hires();
	}
	
	@Override
	protected void optimizeAttributes() {
		if (config.dither_alg != Config.DITHERING.ADAPTIVE)
			return;

		// Korekcja gamma przed optymalizacją (usuń tę linijkę z metody hires(), żeby nie robić jej 2 razy!)
		Gfx.gammaCorrection(pixels, 0.85f);

		// Rozdzielamy 16 kolorów ZX Spectrum na dwie sprzętowe grupy jasności (BRIGHT=0 oraz BRIGHT=1)
		final int[][] normalPalette = new int[8][3];
		final int[][] brightPalette = new int[8][3];

		for (int i = 0; i < 8; i++) {
			normalPalette[i] = palette[i * 2];     // indeksy 0, 2, 4, 6, 8, 10, 12, 14
			brightPalette[i] = palette[i * 2 + 1]; // indeksy 1, 3, 5, 7, 9, 11, 13, 15
		}

		// Kopie robocze obrazu dla obu wariantów jasności
		final byte[] pixelsNormal = pixels.clone();
		final byte[] pixelsBright = pixels.clone();

		// Optymalizujemy bloki 8x8 osobno dla trybu NORMAL i trybu BRIGHT
		AttributeClashOptimizer.optimize(
				pixelsNormal, edgeMagnitude, normalPalette, colorAlg,
				256, 192, 8, 8, 2, null
		);
		AttributeClashOptimizer.optimize(
				pixelsBright, edgeMagnitude, brightPalette, colorAlg,
				256, 192, 8, 8, 2, null
		);

		// Dla każdego bloku 8x8 wybieramy ten wariant (NORMAL vs BRIGHT), który dał mniejszy błąd względem oryginału
		final int width3 = 256 * 3;
		for (int by = 0; by < 192; by += 8) {
			for (int bx = 0; bx < 256; bx += 8) {
				float errNormal = 0.0f;
				float errBright = 0.0f;

				for (int y0 = 0; y0 < 8; y0++) {
					final int rowOffset = (by + y0) * width3;
					for (int x0 = 0; x0 < 8; x0++) {
						final int pyx = rowOffset + (bx + x0) * 3;

						final int r = pixels[pyx] & 0xff;
						final int g = pixels[pyx + 1] & 0xff;
						final int b = pixels[pyx + 2] & 0xff;

						errNormal += Gfx.getDistance(colorAlg, r, g, b,
								pixelsNormal[pyx] & 0xff, pixelsNormal[pyx + 1] & 0xff, pixelsNormal[pyx + 2] & 0xff);
						errBright += Gfx.getDistance(colorAlg, r, g, b,
								pixelsBright[pyx] & 0xff, pixelsBright[pyx + 1] & 0xff, pixelsBright[pyx + 2] & 0xff);
					}
				}

				final byte[] winner = (errBright < errNormal) ? pixelsBright : pixelsNormal;
				for (int y0 = 0; y0 < 8; y0++) {
					final int rowOffset = (by + y0) * width3;
					for (int x0 = 0; x0 < 8; x0++) {
						final int pyx = rowOffset + (bx + x0) * 3;
						pixels[pyx]     = winner[pyx];
						pixels[pyx + 1] = winner[pyx + 1];
						pixels[pyx + 2] = winner[pyx + 2];
					}
				}
			}
		}
	}

	protected void hires() {
		
		final int occurrence[] = new int[16];
		final int localPalette[][] = new int[2][3];

		for (int y = 0; y < 192; y += 8) { // every 8 line
			final int p = y * 256 * 3;

			for (int x = 0; x < 256; x += 8) { // every 8 pixel
				final int offset = p + x * 3;
				int f = 0, n = 0;

				Arrays.fill(occurrence, 0);

				// get 8x8 tile palette
				for (int y0 = 0; y0 < 8; y0 += 1) {
					for (int x0 = 0; x0 < 24; x0 += 3) {
						final int position = offset + y0 * 256 * 3 + x0;

						final int r = pixels[position + 0] & 0xff;
						final int g = pixels[position + 1] & 0xff;
						final int b = pixels[position + 2] & 0xff;

						occurrence[Gfx.getColorIndex(colorAlg, palette, r, g, b)]++;
					}
				}

				int o = 0;

				for (int i = 0; i < 16; i++)
					if (occurrence[i] > o) {
						o = occurrence[i];
						f = i;
					}

				final int fr = palette[f][0];
				final int fg = palette[f][1];
				final int fb = palette[f][2];
				
				int bestScore = Integer.MIN_VALUE;
				int bestContrast = Integer.MIN_VALUE;
				n = f;

				final int fluma = (int) Gfx.getLuma(fr, fg, fb);
				final int contrastThreshold = 60;

				for (int i = 0; i < 16; i++) {
				    if (occurrence[i] == 0 || i == f)
				        continue;

				    final int r2 = palette[i][0];
				    final int g2 = palette[i][1];
				    final int b2 = palette[i][2];

				    final int luma2 = (int) Gfx.getLuma(r2, g2, b2);
				    final int contrast = Math.abs(luma2 - fluma);

				    if (contrast > bestContrast)
				        bestContrast = contrast;

				    final int score = occurrence[i] * 20 + contrast / 8;
				    if (score > bestScore) {
				        bestScore = score;
				        n = i;
				    }
				}

				// jeśli nawet najlepszy kandydat ma za mały kontrast, wymuś czarny
				if (config.dither_alg != Config.DITHERING.ADAPTIVE && bestContrast < contrastThreshold)
				    n = 0;

				final int nr = palette[n][0];
				final int ng = palette[n][1];
				final int nb = palette[n][2];

				localPalette[0][0] = fr;
				localPalette[0][1] = fg;
				localPalette[0][2] = fb;

				localPalette[1][0] = nr;
				localPalette[1][1] = ng;
				localPalette[1][2] = nb;

				final int address = (y >> 3) * 32 + (x >> 3);

				final int ink = f >> 1;
				final int paper = n >> 1;

				final int bright = (((f | n) & 1) << 6);

				attribs[address] = ((paper & 0xf) << 3) | (ink & 0x7) | bright;
				int value = 0, bitcount = 0;

				for (int y0 = 0; y0 < 8; y0++) {
					final int k0 = offset + y0 * 256 * 3;

					for (int x0 = 0; x0 < 8; x0++) {
						final int pyx0 = k0 + x0 * 3;

						final int r = pixels[pyx0 + 0] & 0xff;
						final int g = pixels[pyx0 + 1] & 0xff;
						final int b = pixels[pyx0 + 2] & 0xff;

						final int color = Gfx.getColorIndex(colorAlg, localPalette, r, g, b);
						value = (color == 0) ? (value << 1) | 1 : value << 1;

						if (bitcount % 8 == 7) {
							final int zxOffset = (((y + y0) & 0x07) << 8) | (((y + y0) & 0x38) << 2)
									| (((y + y0) & 0xC0) << 5) | (x >> 3);

							bitmap[zxOffset] = value;
							value = 0;
						}

						bitcount += 1;

						pixels[pyx0 + 0] = (byte) localPalette[color][0];
						pixels[pyx0 + 1] = (byte) localPalette[color][1];
						pixels[pyx0 + 2] = (byte) localPalette[color][2];
					}
				}
			}
		}
	}

	@Override
	protected int getColorBitDepth() {
		switch (config.dither_alg) {
		case BAYER2x2:
			return 3;
		default:
			return 32;
		}
	}
}