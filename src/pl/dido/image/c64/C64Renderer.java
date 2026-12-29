package pl.dido.image.c64;

import java.awt.image.BufferedImage;
import java.util.Arrays;

import pl.dido.image.renderer.AbstractRenderer;
import pl.dido.image.utils.AttributeClashOptimizer;
import pl.dido.image.utils.C64PaletteCalculator;
import pl.dido.image.utils.Config.DITHERING;
import pl.dido.image.utils.Gfx;

public class C64Renderer extends AbstractRenderer {

	protected int bitmap[] = new int[40 * 200];
	protected int screen[] = new int[1000];

	protected int nibbles[] = new int[1000];
	protected int backgroundColor = 0;

	public C64Renderer(final BufferedImage image, final C64Config config) {
		super(image, config);
		palette = new int[16][3];
	}

	@Override
	protected void setupPalette() {
		palette = C64PaletteCalculator.getCalculatedPalette();
		super.setupPalette();

		palette = getPictureColors(8);
	}

	@Override
	protected void optimizeAttributes() {
		if (config.dither_alg != DITHERING.ADAPTIVE)
			return; // Pozostaw oryginalne zachowanie dla pozostałych trybów

		switch (((C64Config) config).screen_mode) {
		case HIRES:
			AttributeClashOptimizer.optimize(pixels, edgeMagnitude, palette, colorAlg, 320, 200, 8, 8, 2, null);
			break;

		case MULTICOLOR:
			for (int y = 0; y < 200; y++) {
				final int row = y * 320 * 3;

				for (int x = 0; x < 320 * 3; x += 6) {
					final int p1 = row + x;
					
					final int p2 = p1 + 3;
					for (int c = 0; c < 3; c++) {
						
						final byte avg = (byte) (((pixels[p1 + c] & 0xff) + (pixels[p2 + c] & 0xff)) >> 1);
						pixels[p1 + c] = avg;
						pixels[p2 + c] = avg;
					}
				}
			}

			this.backgroundColor = calculateGlobalBackground();
			AttributeClashOptimizer.optimize(pixels, edgeMagnitude, palette, colorAlg, 320, 200, 8, 8, 4,
					new int[] { this.backgroundColor });
			break;
		}
	}

	private int calculateGlobalBackground() {
		final int[] counts = new int[palette.length];
		for (int i = 0; i < pixels.length; i += 3) {
		
			final int r = pixels[i] & 0xff;
			final int g = pixels[i + 1] & 0xff;
			
			final int b = pixels[i + 2] & 0xff;
			counts[getColorIndex(r, g, b)]++;
		}

		int bestIdx = 0;
		for (int i = 1; i < counts.length; i++)
			if (counts[i] > counts[bestIdx])
				bestIdx = i;

		return bestIdx;
	}

	@Override
	protected void imagePostproces() {
		switch (((C64Config) config).screen_mode) {
		case HIRES:
			switch (config.dither_alg) {
			case BAYER2x2, BAYER4x4, BAYER8x8, BAYER16x16, BLUE8x8, BLUE16x16, ADAPTIVE:
				hiresOrdered();
				break;
			default:
				hires();
				break;
			}

			break;
		case MULTICOLOR:
			switch (config.dither_alg) {
			case BAYER2x2, BAYER4x4, BAYER8x8, BAYER16x16, BLUE8x8, BLUE16x16, ADAPTIVE:
				lowresOrdered();
				break;
			default:
				lowres();
				break;
			}

			break;
		}
	}

	protected void hires() {
		final int work[] = new int[64 * 3];
		int bitmapIndex = 0;

		for (int y = 0; y < 200; y += 8) {
			final int p = y * 320 * 3;

			for (int x = 0; x < 320; x += 8) {
				final int offset = p + x * 3;

				float min = 255;
				float max = 0;

				int index = 0;
				int f = 0, n = 0;

				// 8x8 tile
				for (int y0 = 0; y0 < 8; y0++) {
					for (int x0 = 0; x0 < 24; x0 += 3) {
						final int position = offset + y0 * 320 * 3 + x0;

						int r = pixels[position] & 0xff;
						int g = pixels[position + 1] & 0xff;
						int b = pixels[position + 2] & 0xff;

						work[index++] = r;
						work[index++] = g;
						work[index++] = b;

						if (((C64Config) config).dither_alg != DITHERING.ADAPTIVE)
							switch (((C64Config) config).luma_pixels) {
							case OUTER:
								if (x0 > 6 && x0 < 18 && y0 > 2 && y0 < 6) // consider only outer pixels
									continue;
								break;
							case INNER:
								if (((y0 << 3) + x0) % 2 == 0) // gets only even pixels
									continue;
								break;
							}

						final int color = getColorIndex(r, g, b);
						final float luma = Gfx.getLuma(r, g, b);

						if (luma > max) {
							max = luma;
							f = color;
						}

						if (luma < min) {
							min = luma;
							n = color;
						}
					}
				}

				screen[(y >> 3) * 40 + (x >> 3)] = ((f & 0xf) << 4) | (n & 0xf);

				for (int y0 = 0; y0 < 8; y0++) {
					final int k1 = (y0 + 1) * 24;
					final int k2 = (y0 + 2) * 24;

					int value = 0;
					for (int x0 = 0; x0 < 24; x0 += 3) {
						final int pyx0 = y0 * 24 + x0;
						final int py1x0 = k1 + x0;
						final int py2x0 = k2 + x0;

						final int r = work[pyx0];
						final int g = work[pyx0 + 1];
						final int b = work[pyx0 + 2];

						final int cf[] = palette[f];
						final int fr = cf[0];
						final int fg = cf[1];
						final int fb = cf[2];

						final int cn[] = palette[n];
						int nr = cn[0];
						int ng = cn[1];
						int nb = cn[2];

						final float d1, d2;
						d1 = getDistance(r, g, b, fr, fg, fb);
						d2 = getDistance(r, g, b, nr, ng, nb);

						if (d1 < d2) {
							nr = fr;
							ng = fg;
							nb = fb;

							value = (value << 1) | 1;
						} else
							value <<= 1;

						final int position = offset + y0 * 320 * 3 + x0;

						pixels[position] = (byte) nr;
						pixels[position + 1] = (byte) ng;
						pixels[position + 2] = (byte) nb;

						if (config.dither_alg != DITHERING.NONE) {
							final int r_error = Gfx.saturateByte(r - nr);
							final int g_error = Gfx.saturateByte(g - ng);
							final int b_error = Gfx.saturateByte(b - nb);

							switch (config.dither_alg) {
							case FLOYDS:
								if (x0 < 21) {
									work[pyx0 + 3] += (r_error * 7) / 16;
									work[pyx0 + 3 + 1] += (g_error * 7) / 16;
									work[pyx0 + 3 + 2] += (b_error * 7) / 16;
								}

								if (y0 < 7) {
									if (x0 > 0) {
										work[py1x0 - 3] += (r_error * 3) / 16;
										work[py1x0 - 3 + 1] += (g_error * 3) / 16;
										work[py1x0 - 3 + 2] += (b_error * 3) / 16;
									}

									work[py1x0] += (r_error * 5) / 16;
									work[py1x0 + 1] += (g_error * 5) / 16;
									work[py1x0 + 2] += (b_error * 5) / 16;

									if (x0 < 21) {
										work[py1x0 + 3] += r_error / 16;
										work[py1x0 + 3 + 1] += g_error / 16;
										work[py1x0 + 3 + 2] += b_error / 16;
									}
								}
								break;
							case ATKINSON:
								if (x0 < 21) {
									work[pyx0 + 3] += r_error >> 3;
									work[pyx0 + 3 + 1] += g_error >> 3;
									work[pyx0 + 3 + 2] += b_error >> 3;

									if (x0 < 18) {
										work[pyx0 + 6] += r_error >> 3;
										work[pyx0 + 6 + 1] += g_error >> 3;
										work[pyx0 + 6 + 2] += b_error >> 3;
									}
								}

								if (y0 < 7) {
									if (x0 > 0) {
										work[py1x0 - 3] += r_error >> 3;
										work[py1x0 - 3 + 1] += g_error >> 3;
										work[py1x0 - 3 + 2] += b_error >> 3;
									}

									work[py1x0] += r_error >> 3;
									work[py1x0 + 1] += g_error >> 3;
									work[py1x0 + 2] += b_error >> 3;

									if (x0 < 21) {
										work[py1x0 + 3] += r_error >> 3;
										work[py1x0 + 3 + 1] += g_error >> 3;
										work[py1x0 + 3 + 2] += b_error >> 3;
									}

									if (y0 < 6) {
										work[py2x0] += r_error >> 3;
										work[py2x0 + 1] += g_error >> 3;
										work[py2x0 + 2] += b_error >> 3;
									}
								}

								break;
							default:
								break;
							}
						}
					}

					bitmap[bitmapIndex++] = value;
				}
			}
		}
	}

	protected void hiresOrdered() {
		final int work[] = new int[64 * 3];
		int bitmapIndex = 0;

		final int N = palette.length;
		final float dists[][] = new float[N][N];
		final int localPalette[][] = new int[2][3];

		float max = 0;
		for (int i = 0; i < N; i++)
			for (int j = 0; j < N; j++) {

				final float m = getDistance(palette[i][0], palette[i][1], palette[i][2], palette[j][0], palette[j][1],
						palette[j][2]);
				if (m > max)
					max = m;

				dists[i][j] = m;
			}

		final float occurrence[] = new float[N];
		final float score[] = new float[N];

		for (int y = 0; y < 200; y += 8) {
			final int p = y * 320 * 3;

			for (int x = 0; x < 320; x += 8) {
				final int offset = p + x * 3;

				int index = 0;
				int f = 0, n = 0;

				Arrays.fill(occurrence, 0f);

				// 8x8 tile
				for (int y0 = 0; y0 < 8; y0++) {
					for (int x0 = 0; x0 < 24; x0 += 3) {
						final int position = offset + y0 * 320 * 3 + x0;

						final int r = pixels[position] & 0xff;
						final int g = pixels[position + 1] & 0xff;
						final int b = pixels[position + 2] & 0xff;

						work[index++] = r;
						work[index++] = g;
						work[index++] = b;

						if (((C64Config) config).dither_alg != DITHERING.ADAPTIVE)
							switch (((C64Config) config).luma_pixels) {
							case OUTER:
								if (x0 > 6 && x0 < 18 && y0 > 2 && y0 < 6) // consider only outer pixels
									continue;
								break;
							case INNER:
								if (((y0 << 3) + x0) % 2 == 0) // gets only even pixels
									continue;
								break;
							}

						occurrence[getColorIndex(r, g, b)]++;
					}
				}

				for (int i = 0; i < N; i++) {
					float sum = 0;
					final float a = occurrence[i];

					if (a > 0)
						for (int j = 0; j < N; j++)
							sum += (occurrence[j] > 0 ? 1f : 0f) * (1f - dists[i][j] / max);

					score[i] = sum * a;
				}

				f = 0;

				float best = -Float.MAX_VALUE;
				for (int i = 0; i < N; i++)
					if (score[i] > best) {
						best = score[i];
						f = i;
					}

				n = (f == 0 ? 1 : 0);

				float second = -Float.MAX_VALUE;
				for (int i = 0; i < N; i++)
					if (i != f && score[i] > second) {
						second = score[i];
						n = i;
					}

				f = getColorIndex(palette[f][0], palette[f][1], palette[f][2]);
				n = getColorIndex(palette[n][0], palette[n][1], palette[n][2]);

				screen[(y >> 3) * 40 + (x >> 3)] = ((f & 0xf) << 4) | (n & 0xf);

				localPalette[0][0] = palette[n][0];
				localPalette[0][1] = palette[n][1];
				localPalette[0][2] = palette[n][2];

				localPalette[1][0] = palette[f][0];
				localPalette[1][1] = palette[f][1];
				localPalette[1][2] = palette[f][2];

				for (int y0 = 0; y0 < 8; y0++) {
					final int k = y0 * 24;

					int value = 0;
					for (int x0 = 0; x0 < 8; x0++) {
						final int pyx0 = k + x0 * 3;

						final int r = work[pyx0];
						final int g = work[pyx0 + 1];
						final int b = work[pyx0 + 2];

						final int color = Gfx.getColorIndex(colorAlg, localPalette, r, g, b);

						if (color == 1)
							value = (value << 1) | 1;
						else
							value = value << 1;

						final int position = offset + y0 * 320 * 3 + x0 * 3;

						pixels[position] = (byte) localPalette[color][0];
						pixels[position + 1] = (byte) localPalette[color][1];
						pixels[position + 2] = (byte) localPalette[color][2];
					}

					bitmap[bitmapIndex++] = value;
				}
			}
		}
	}

	protected void lowres() {
		final int[] newPixels = new int[160 * 200 * 3]; // 160x200
		int bitmapIndex = 0;

		int br = 0;
		int bg = 0;
		int bb = 0;

		// shrinking 320x200 -> 160x200
		for (int y = 0; y < 200; y += 8) {
			final int p1 = y * 320 * 3;
			final int p2 = y * 160 * 3;

			for (int x = 0; x < 40; x++) {
				final int o1 = p1 + x * 8 * 3;
				final int o2 = p2 + x * 4 * 3;

				// 8x8 tile -> 4x8 tile
				for (int ty = 0; ty < 8; ty++) {
					for (int tx = 0, qx = 0; tx < 24; tx += 6, qx += 3) {
						final int ph = o1 + ty * 320 * 3 + tx;
						final int pl = o2 + ty * 160 * 3 + qx;

						final int r1 = pixels[ph] & 0xff;
						final int g1 = pixels[ph + 1] & 0xff;
						final int b1 = pixels[ph + 2] & 0xff;

						final int r2 = pixels[ph + 3] & 0xff;
						final int g2 = pixels[ph + 4] & 0xff;
						final int b2 = pixels[ph + 5] & 0xff;

						final int r, g, b;
						switch (((C64Config) config).pixel_merge) {
						case AVERAGE:
							// average color
							r = (r1 + r2) >> 1;
							g = (g1 + g2) >> 1;
							b = (b1 + b2) >> 1;
							break;
						default:
							final float l1 = Gfx.getLuma(r1, g1, b1);
							final float l2 = Gfx.getLuma(r2, g2, b2);

							final float sum = l1 + l2;
							if (sum > 0) {
								r = (int) ((r1 * l1 + r2 * l2) / sum);
								g = (int) ((g1 * l1 + g2 * l2) / sum);
								b = (int) ((b1 * l1 + b2 * l2) / sum);
							} else {
								r = ((r1 + r2) >> 1);
								g = ((g1 + g2) >> 1);
								b = ((b1 + b2) >> 1);
							}

							break;
						}

						final int c[] = palette[getColorIndex(r, g, b)];
						br += c[0];
						bg += c[1];
						bb += c[2];

						newPixels[pl] = c[0];
						newPixels[pl + 1] = c[1];
						newPixels[pl + 2] = c[2];
					}
				}
			}
		}

		final int work[] = new int[32 * 3];

		// 4x8 tile palette
		final int tilePalette[][] = new int[4][3];
		br /= 32000;
		bg /= 32000;
		bb /= 32000;

		backgroundColor = getColorIndex(br, bg, bb);
		br = palette[backgroundColor][0];
		bg = palette[backgroundColor][1];
		bb = palette[backgroundColor][2];

		final int occurrence[] = new int[16];

		for (int y = 0; y < 200; y += 8) {
			final int p1 = y * 160 * 3;

			for (int x = 0; x < 40; x++) {
				Arrays.fill(occurrence, 0);

				final int o1 = p1 + x * 4 * 3;
				int index = 0;

				// common color
				tilePalette[0][0] = br;
				tilePalette[0][1] = bg;
				tilePalette[0][2] = bb;

				for (int y0 = 0; y0 < 8; y0++) {
					for (int x0 = 0; x0 < 12; x0 += 3) {
						final int position = o1 + y0 * 160 * 3 + x0;

						final int r = newPixels[position];
						final int g = newPixels[position + 1];
						final int b = newPixels[position + 2];

						work[index++] = r;
						work[index++] = g;
						work[index++] = b;

						occurrence[getColorIndex(r, g, b)]++;
					}
				}

				int m1 = 0, m2 = 0, m3 = 0;
				int i1 = 0, i2 = 0, i3 = 0;

				// 3 most popular colors
				for (int i = 0; i < 16; i++) {
					final int k = occurrence[i];
					if (k > m1) {
						i3 = i2;
						m3 = m2;

						i2 = i1;
						m2 = m1;

						i1 = i;
						m1 = k;
					} else if (k > m2) {
						i3 = i2;
						m3 = m2;

						i2 = i;
						m2 = k;
					} else if (k > m3) {
						i3 = i;
						m3 = k;
					}
				}

				int t[] = tilePalette[1];
				int p[] = palette[i1];

				t[0] = p[0];
				t[1] = p[1];
				t[2] = p[2];

				t = tilePalette[2];
				p = palette[i2];

				t[0] = p[0];
				t[1] = p[1];
				t[2] = p[2];

				t = tilePalette[3];
				p = palette[i3];

				t[0] = p[0];
				t[1] = p[1];
				t[2] = p[2];

				int position = (y >> 3) * 40 + x;
				screen[position] = ((i1 & 0xf) << 4) | (i2 & 0xf);
				nibbles[position] = i3;

				int value = 0, bitcount = 0;
				for (int y0 = 0; y0 < 8; y0++) {
					final int k1 = (y0 + 1) * 12;
					final int k2 = (y0 + 2) * 12;

					for (int x0 = 0; x0 < 12; x0 += 3) {
						final int pyx0 = y0 * 12 + x0;
						final int py1x0 = k1 + x0;
						final int py2x0 = k2 + x0;

						final int r = work[pyx0];
						final int g = work[pyx0 + 1];
						final int b = work[pyx0 + 2];

						index = Gfx.getColorIndex(colorAlg, tilePalette, r, g, b);
						final int c[] = tilePalette[index];

						final int nr = c[0];
						final int ng = c[1];
						final int nb = c[2];

						work[pyx0] = nr;
						work[pyx0 + 1] = ng;
						work[pyx0 + 2] = nb;

						value = (value << 2) | (index & 0x3);
						if (bitcount % 4 == 3) {
							bitmap[bitmapIndex++] = value;
							value = 0;
						}

						bitcount += 1;

						if (config.dither_alg != DITHERING.NONE) {
							final int r_error = Gfx.saturateByte(r - nr);
							final int g_error = Gfx.saturateByte(g - ng);
							final int b_error = Gfx.saturateByte(b - nb);

							switch (config.dither_alg) {
							case FLOYDS:
								if (x0 < 9) {
									work[pyx0 + 3] += r_error * 7 / 16;
									work[pyx0 + 3 + 1] += g_error * 7 / 16;
									work[pyx0 + 3 + 2] += b_error * 7 / 16;
								}
								if (y0 < 7) {
									if (x0 > 0) {
										work[py1x0 - 3] += r_error * 3 / 16;
										work[py1x0 - 3 + 1] += g_error * 3 / 16;
										work[py1x0 - 3 + 2] += b_error * 3 / 16;
									}

									work[py1x0] += r_error * 5 / 16;
									work[py1x0 + 1] += g_error * 5 / 16;
									work[py1x0 + 2] += b_error * 5 / 16;

									if (x0 < 9) {
										work[py1x0 + 3] += r_error / 16;
										work[py1x0 + 3 + 1] += g_error / 16;
										work[py1x0 + 3 + 2] += b_error / 16;
									}
								}
								break;
							case ATKINSON:
								if (x0 < 9) {
									work[pyx0 + 3] += r_error * 1 / 8;
									work[pyx0 + 3 + 1] += g_error * 1 / 8;
									work[pyx0 + 3 + 2] += b_error * 1 / 8;

									if (x0 < 6) {
										work[pyx0 + 6] += r_error * 1 / 8;
										work[pyx0 + 6 + 1] += g_error * 1 / 8;
										work[pyx0 + 6 + 2] += b_error * 1 / 8;
									}
								}
								if (y0 < 7) {
									if (x0 > 0) {
										work[py1x0 - 3] += r_error * 1 / 8;
										work[py1x0 - 3 + 1] += g_error * 1 / 8;
										work[py1x0 - 3 + 2] += b_error * 1 / 8;
									}

									work[py1x0] += r_error * 1 / 8;
									work[py1x0 + 1] += g_error * 1 / 8;
									work[py1x0 + 2] += b_error * 1 / 8;

									if (x0 < 9) {
										work[py1x0 + 3] += r_error * 1 / 8;
										work[py1x0 + 3 + 1] += g_error * 1 / 8;
										work[py1x0 + 3 + 2] += b_error * 1 / 8;
									}

									if (y0 < 6) {
										work[py2x0] += r_error * 1 / 8;
										work[py2x0 + 1] += g_error * 1 / 8;
										work[py2x0 + 2] += b_error * 1 / 8;
									}
								}

								break;
							default:
								break;
							}
						}
					}
				}

				index = 0;

				// show results
				final int p2 = y * 320 * 3;
				final int o2 = p2 + x * 24;

				for (int ty = 0; ty < 8; ty++)
					for (int tx = 0; tx < 24; tx += 6) {
						position = o2 + ty * 320 * 3 + tx;

						pixels[position] = (byte) work[index];
						pixels[position + 3] = (byte) work[index++];

						pixels[position + 1] = (byte) work[index];
						pixels[position + 4] = (byte) work[index++];

						pixels[position + 2] = (byte) work[index];
						pixels[position + 5] = (byte) work[index++];
					}
			}
		}
	}

	protected void lowresOrdered() {
		final int[] newPixels = new int[160 * 200 * 3]; // 160x200
		int bitmapIndex = 0;

		final int N = palette.length;
		int sr = 0, sg = 0, sb = 0;

		// shrinking 320x200 -> 160x200
		for (int y = 0; y < 200; y += 8) {
			final int p1 = y * 320 * 3;
			final int p2 = y * 160 * 3;

			for (int x = 0; x < 40; x++) {
				final int o1 = p1 + x * 8 * 3;
				final int o2 = p2 + x * 4 * 3;

				// 8x8 tile -> 4x8 tile
				for (int ty = 0; ty < 8; ty++) {
					for (int tx = 0, qx = 0; tx < 24; tx += 6, qx += 3) {
						final int ph = o1 + ty * 320 * 3 + tx;
						final int pl = o2 + ty * 160 * 3 + qx;

						final int r1 = pixels[ph] & 0xff;
						final int g1 = pixels[ph + 1] & 0xff;
						final int b1 = pixels[ph + 2] & 0xff;

						final int r2 = pixels[ph + 3] & 0xff;
						final int g2 = pixels[ph + 4] & 0xff;
						final int b2 = pixels[ph + 5] & 0xff;

						final int r, g, b;
						switch (((C64Config) config).pixel_merge) {
						case AVERAGE:
							// average color
							r = (r1 + r2) >> 1;
							g = (g1 + g2) >> 1;
							b = (b1 + b2) >> 1;
							break;
						default:
							final float l1 = Gfx.getLuma(r1, g1, b1);
							final float l2 = Gfx.getLuma(r2, g2, b2);

							final float sum = l1 + l2;
							if (sum > 0) {
								r = (int) ((r1 * l1 + r2 * l2) / sum);
								g = (int) ((g1 * l1 + g2 * l2) / sum);
								b = (int) ((b1 * l1 + b2 * l2) / sum);
							} else {
								r = ((r1 + r2) >> 1);
								g = ((g1 + g2) >> 1);
								b = ((b1 + b2) >> 1);
							}

							break;
						}

						final int i = getColorIndex(r, g, b);

						sr += r;
						sg += g;
						sb += b;

						final int c[] = palette[i];
						newPixels[pl] = c[0];
						newPixels[pl + 1] = c[1];
						newPixels[pl + 2] = c[2];
					}
				}
			}
		}

		final int work[] = new int[32 * 3];
		sr /= 160 * 200;
		sg /= 160 * 200;
		sb /= 160 * 200;

		// 4x8 tile palette
		final int tilePalette[][] = new int[4][3];
		if (config.dither_alg != DITHERING.ADAPTIVE) {

			final int bc8 = getColorIndex(sr, sg, sb);
			backgroundColor = getColorIndex(palette[bc8][0], palette[bc8][1], palette[bc8][2]);
		}

		final int occurrence[] = new int[N];
		for (int y = 0; y < 200; y += 8) {
			final int p1 = y * 160 * 3;

			for (int x = 0; x < 40; x++) {
				Arrays.fill(occurrence, 0);

				final int o1 = p1 + x * 4 * 3;
				int index = 0;

				// common color
				tilePalette[0][0] = palette[backgroundColor][0];
				tilePalette[0][1] = palette[backgroundColor][1];
				tilePalette[0][2] = palette[backgroundColor][2];

				for (int y0 = 0; y0 < 8; y0++) {
					for (int x0 = 0; x0 < 12; x0 += 3) {
						final int position = o1 + y0 * 160 * 3 + x0;

						final int r = newPixels[position];
						final int g = newPixels[position + 1];
						final int b = newPixels[position + 2];

						work[index++] = r;
						work[index++] = g;
						work[index++] = b;

						final int color = getColorIndex(r, g, b);
						occurrence[color]++;
					}
				}

				int m1 = 0, m2 = 0, m3 = 0;
				int i1 = 0, i2 = 0, i3 = 0;

				// 3 most popular colors
				for (int i = 0; i < N; i++) {
					final int k = occurrence[i];
					if (k > m1) {
						i3 = i2;
						m3 = m2;

						i2 = i1;
						m2 = m1;

						i1 = i;
						m1 = k;
					} else if (k > m2) {
						i3 = i2;
						m3 = m2;

						i2 = i;
						m2 = k;
					} else if (k > m3) {
						i3 = i;
						m3 = k;
					}
				}

				int t[] = tilePalette[1];
				i1 = getColorIndex(palette[i1][0], palette[i1][1], palette[i1][2]);

				int p[] = palette[i1];

				t[0] = p[0];
				t[1] = p[1];
				t[2] = p[2];

				t = tilePalette[2];

				i2 = getColorIndex(palette[i2][0], palette[i2][1], palette[i2][2]);
				p = palette[i2];

				t[0] = p[0];
				t[1] = p[1];
				t[2] = p[2];

				t = tilePalette[3];

				i3 = getColorIndex(palette[i3][0], palette[i3][1], palette[i3][2]);
				p = palette[i3];

				t[0] = p[0];
				t[1] = p[1];
				t[2] = p[2];

				int position = (y >> 3) * 40 + x;
				screen[position] = ((i1 & 0xf) << 4) | (i2 & 0xf);
				nibbles[position] = i3;

				int value = 0, bitcount = 0;
				for (int y0 = 0; y0 < 8; y0++) {

					for (int x0 = 0; x0 < 4; x0++) {
						final int pyx0 = y0 * 12 + x0 * 3;

						int r = work[pyx0];
						int g = work[pyx0 + 1];
						int b = work[pyx0 + 2];

						index = Gfx.getColorIndex(colorAlg, tilePalette, r, g, b);
						final int c[] = tilePalette[index];

						final int nr = c[0];
						final int ng = c[1];
						final int nb = c[2];

						work[pyx0] = nr;
						work[pyx0 + 1] = ng;
						work[pyx0 + 2] = nb;

						value = (value << 2) | (index & 0x3);
						if (bitcount % 4 == 3) {
							bitmap[bitmapIndex++] = value;
							value = 0;
						}

						bitcount += 1;
					}
				}

				index = 0;

				// show results
				final int p2 = y * 320 * 3;
				final int o2 = p2 + x * 24;

				for (int ty = 0; ty < 8; ty++)
					for (int tx = 0; tx < 24; tx += 6) {
						position = o2 + ty * 320 * 3 + tx;

						pixels[position + 0] = (byte) work[index];
						pixels[position + 1] = (byte) work[index + 1];
						pixels[position + 2] = (byte) work[index + 2];

						pixels[position + 3] = (byte) work[index];
						pixels[position + 4] = (byte) work[index + 1];
						pixels[position + 5] = (byte) work[index + 2];

						index += 3;
					}
			}
		}
	}

	@Override
	protected int getColorBitDepth() {
		switch (config.dither_alg) {
		case BLUE16x16, BLUE8x8:
			return 16;
		case NOISE:
			return 3;
		default:
			return 8;
		}
	}
}