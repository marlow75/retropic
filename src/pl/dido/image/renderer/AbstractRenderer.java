package pl.dido.image.renderer;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import pl.dido.image.utils.Config;
import pl.dido.image.utils.Config.DITHERING;
import pl.dido.image.utils.Config.NEAREST_COLOR;
import pl.dido.image.utils.Gfx;
import pl.dido.image.utils.PALcodec;

public abstract class AbstractRenderer {

	// bank 4 macierzy kierunkowych (wartości 0..15)
	private static final int[][] HORIZONTAL_4X4 = { { 0, 2, 1, 3 }, { 8, 10, 9, 11 }, { 4, 6, 5, 7 },
			{ 12, 14, 13, 15 } };

	private static final int[][] VERTICAL_4X4 = { { 0, 8, 4, 12 }, { 2, 10, 6, 14 }, { 1, 9, 5, 13 },
			{ 3, 11, 7, 15 } };

	private static final int[][] DIAGONAL_RIGHT_4X4 = { { 0, 4, 8, 12 }, { 5, 9, 13, 1 }, { 10, 14, 2, 6 },
			{ 15, 3, 7, 11 } };

	private static final int[][] DIAGONAL_LEFT_4X4 = { { 12, 8, 4, 0 }, { 1, 13, 9, 5 }, { 6, 2, 14, 10 },
			{ 11, 7, 3, 15 } };

	private static final int[][] CHECKER_4x4 = { { 0, 8, 2, 10 }, { 12, 4, 14, 6 }, { 3, 11, 1, 9 }, { 15, 7, 13, 5 } };

	public int palette[][];
	public byte pixels[];

	protected float[] edgeMagnitude;
	protected float[] edgeAngle; // Opcjonalnie, jeśli chcesz zapisać też kąty dla macierzy kierunkowych

	// screen size
	protected int screenWidth;
	protected int screenHeight;

	protected int[] work = null;
	protected float coefficients[];

	protected BufferedImage image;
	protected NEAREST_COLOR colorAlg;

	public Config config;
	protected AbstractRendererRunner runner;

	private void initialize(final Config config) {
		this.config = config;

		screenWidth = config.getScreenWidth();
		screenHeight = config.getScreenHeight();

		colorAlg = config.color_alg;
	}

	protected abstract int getColorBitDepth();
	protected void optimizeAttributes() {}
	
	public AbstractRenderer(final Config config) {
		initialize(config);
	}

	public AbstractRenderer(final BufferedImage image, final Config config) {
		initialize(config);
		setImage(image);
	}

	public void setImage(final BufferedImage image) {
		this.image = Gfx.scaleImage(image, screenWidth, screenHeight, config.preserve_aspect);
		pixels = ((DataBufferByte) this.image.getRaster().getDataBuffer()).getData();
	}

	public BufferedImage getImage() {
		return image;
	}

	protected void adaptiveDithering() {
		final int width3 = screenWidth * 3;

		final float baseStrength = Math.max(12.0f, config.error_threshold * 3.0f);
		final float hardEdgeLimit = 240.0f;

		final float flatSurfaceLimit = 35.0f;
		final boolean isInterlace = (screenHeight > screenWidth);

		for (int y = 0; y < screenHeight; y++) {
			final int rowOffset = y * width3;
			final int lumaRow = y * screenWidth;
			final int matY = isInterlace ? ((y >> 1) & 3) : (y & 3);

			for (int x = 0; x < screenWidth; x++) {
				final int idx = lumaRow + x;
				final float mag = this.edgeMagnitude[idx];

				// Chronimy wyłącznie ostre kontury (nie tłumimy miękkich przejść na ciele i
				// tle!)
				if (mag >= hardEdgeLimit)
					continue;

				// Wygaszanie dopiero tuż przy samej ostrej krawędzi (powyżej 70% progu)
				float edgeDamping = 1.0f;
				if (mag > hardEdgeLimit * 0.7f)
					edgeDamping = 1.0f - ((mag - hardEdgeLimit * 0.7f) / (hardEdgeLimit * 0.3f));

				// Dobór macierzy w zależności od przebiegu gradientu
				final int[][] matrix;
				if (mag < flatSurfaceLimit)
					matrix = CHECKER_4x4;
				else
					matrix = selectMatrixByAngle(this.edgeAngle[idx]);

				final float threshold = (matrix[matY][x & 3] / 16.0f) - 0.5f;
				final int offset = Math.round(threshold * baseStrength * edgeDamping);

				final int pyx = rowOffset + x * 3;
				final int b = pixels[pyx] & 0xff;
				final int g = pixels[pyx + 1] & 0xff;
				final int r = pixels[pyx + 2] & 0xff;

				pixels[pyx] = (byte) Gfx.saturate(b + offset);
				pixels[pyx + 1] = (byte) Gfx.saturate(g + offset);
				pixels[pyx + 2] = (byte) Gfx.saturate(r + offset);
			}
		}
	}

	private int[][] selectMatrixByAngle(final float angleDeg) {
		float absAngle = Math.abs(angleDeg);
		if (absAngle >= 180.0f)
			absAngle -= 180.0f;

		if (absAngle < 22.5f || absAngle >= 157.5f) {
			return VERTICAL_4X4;
		} else if (absAngle >= 22.5f && absAngle < 67.5f) {
			return (angleDeg > 0) ? DIAGONAL_LEFT_4X4 : DIAGONAL_RIGHT_4X4;
		} else if (absAngle >= 67.5f && absAngle < 112.5f) {
			return HORIZONTAL_4X4; // Najlepsze dla poziomych przejść (niebo, woda, PAL)
		} else {
			return (angleDeg > 0) ? DIAGONAL_RIGHT_4X4 : DIAGONAL_LEFT_4X4;
		}
	}

	protected void computeEdgeMap(final int width, final int height) {
		final int size = width * height;

		this.edgeMagnitude = new float[size];
		this.edgeAngle = new float[size];

		final float[] luma = new float[size];
		for (int i = 0, p = 0; i < size; i++, p += 3) {

			final int r = pixels[p] & 0xff;
			final int g = pixels[p + 1] & 0xff;

			final int b = pixels[p + 2] & 0xff;
			luma[i] = 0.299f * r + 0.587f * g + 0.114f * b;
		}

		for (int y = 0; y < height; y++) {
			final int rowOffset = y * width;

			for (int x = 0; x < width; x++) {
				final float p00 = getLumaClamped(luma, width, height, x - 1, y - 1);
				final float p10 = getLumaClamped(luma, width, height, x, y - 1);
				final float p20 = getLumaClamped(luma, width, height, x + 1, y - 1);

				final float p01 = getLumaClamped(luma, width, height, x - 1, y);
				final float p21 = getLumaClamped(luma, width, height, x + 1, y);

				final float p02 = getLumaClamped(luma, width, height, x - 1, y + 1);
				final float p12 = getLumaClamped(luma, width, height, x, y + 1);
				final float p22 = getLumaClamped(luma, width, height, x + 1, y + 1);

				final float gx = (p20 + 2.0f * p21 + p22) - (p00 + 2.0f * p01 + p02);
				final float gy = (p02 + 2.0f * p12 + p22) - (p00 + 2.0f * p10 + p20);

				final int idx = rowOffset + x;

				this.edgeMagnitude[idx] = (float) Math.hypot(gx, gy);
				this.edgeAngle[idx] = (float) Math.toDegrees(Math.atan2(gy, gx));
			}
		}
	}

	private float getLumaClamped(final float[] luma, final int width, final int height, int x, int y) {
		if (x < 0)
			x = 0;
		else if (x >= width)
			x = width - 1;

		if (y < 0)
			y = 0;
		else if (y >= height)
			y = height - 1;

		return luma[y * width + x];
	}

	protected int[][] getPictureColors(final int min) {
		if (!config.smooth_palette)
			return palette;

		final List<int[]> colors = new ArrayList<>();
		final Set<Integer> indexes = new HashSet<Integer>();

		collectRegionColors(0, 0, screenWidth, screenHeight, colors, min);
		for (int i = 0; i < colors.size(); i++) {
			final int[] c = colors.get(i);

			final int color = getColorIndex(c[0], c[1], c[2]);
			indexes.add(color);
		}

		if (this.edgeMagnitude != null) {
			final int width3 = screenWidth * 3;
			final float highEdgeThreshold = 120.0f; // próg dla wyraźnych konturów i detali

			for (int y = 0; y < screenHeight; y++) {
				final int rowOffset = y * width3;

				for (int x = 0; x < screenWidth; x++) {
					if (this.edgeMagnitude[y * screenWidth + x] >= highEdgeThreshold) {

						final int pyx = rowOffset + x * 3;
						final int r = pixels[pyx] & 0xff;

						final int g = pixels[pyx + 1] & 0xff;
						final int b = pixels[pyx + 2] & 0xff;

						final int edgeColor = getColorIndex(r, g, b);
						indexes.add(edgeColor); // Wymuszamy zachowanie tego koloru w palecie!
					}
				}
			}
		}

		final int[][] palette = new int[this.palette.length][3];
		for (final Integer i : indexes) {
			palette[i][0] = this.palette[i][0];
			palette[i][1] = this.palette[i][1];
			palette[i][2] = this.palette[i][2];
		}

		return palette;
	}

	protected void collectRegionColors(final int x1, final int y1, final int x2, final int y2, final List<int[]> out,
			final int min) {

		final int w = x2 - x1;
		final int h = y2 - y1;

		if (w <= 0 || h <= 0)
			return;

		// Sprawdzamy, czy w tym regionie przebiega silna krawędź Sobela
		final boolean hasStrongEdge = (this.edgeMagnitude != null) && hasEdgeInRegion(x1, y1, x2, y2, 110.0f);

		// Płaski obszar: zatrzymujemy się na standardowym progu 'min' i uśredniamy
		if (!hasStrongEdge && (w <= min || h <= min)) {
			out.add(getAverageColor(x1, y1, x2, y2));
			return;
		}

		// Obszar z krawędzią: dzielimy głębiej aż do małych kafelków (np. 2x2),
		// żeby pobrać czyste kolory obu stron krawędzi bez ich uśredniania!
		if (hasStrongEdge && (w <= 2 || h <= 2)) {
			out.add(getAverageColor(x1, y1, x2, y2));
			return;
		}

		final int xm = x1 + w / 2;
		final int ym = y1 + h / 2;

		// Zapobieganie nieskończonej rekurencji dla wymiarów nieparzystych (np. w == 1)
		if (xm == x1 || ym == y1) {
			out.add(getAverageColor(x1, y1, x2, y2));
			return;
		}

		// 4 ćwiartki
		collectRegionColors(x1, y1, xm, ym, out, min);
		collectRegionColors(xm, y1, x2, ym, out, min);
		collectRegionColors(x1, ym, xm, y2, out, min);
		collectRegionColors(xm, ym, x2, y2, out, min);
	}

	private boolean hasEdgeInRegion(final int x1, final int y1, final int x2, final int y2, final float threshold) {
		for (int y = y1; y < y2; y++) {
			final int rowOffset = y * screenWidth;
			for (int x = x1; x < x2; x++) {
				if (this.edgeMagnitude[rowOffset + x] >= threshold) {
					return true; // Wystarczy jeden piksel krawędzi, by wymusić dalszy podział
				}
			}
		}
		return false;
	}

	protected int[] getAverageColor(final int x1, final int y1, final int x2, final int y2) {
		int r = 0, g = 0, b = 0;
		int count = 0;

		// próbkowanie co 3 piksele
		for (int y = y1; y < y2; y += 3) {
			final int rowBase = y * screenWidth * 3;

			for (int x = x1; x < x2; x += 3) {
				final int address = rowBase + x * 3;

				r += pixels[address + 0] & 0xff;
				g += pixels[address + 1] & 0xff;
				b += pixels[address + 2] & 0xff;

				count++;
			}
		}

		if (count == 0)
			return new int[] { 0, 0, 0 };

		return new int[] { (int) (r / count), (int) (g / count), (int) (b / count) };
	}

	public void imageProcess() {
		switch (config.filter) {
		case NONE:
			break;
		case EMBOSS:
			Gfx.emboss(pixels, screenWidth, screenHeight);
			break;
		case LOWPASS:
			Gfx.lowpassFilter(pixels, config.lowpass_gain);
			break;
		case SHARPEN:
			Gfx.sharpen(pixels, screenWidth, screenHeight);
			break;
		default:
			break;
		}

		processContrast();

		if (config.posterize_level > 0)
			Gfx.posterize(pixels, config.posterize_level);

		if (config.smooth_palette || config.dither_alg == DITHERING.ADAPTIVE)
			computeEdgeMap(screenWidth, screenHeight);

		setupPalette();
		imageDithering();

		switch (config.filter) {
		case EDGES_BLEND:
			final byte buffer[] = new byte[pixels.length];
			System.arraycopy(pixels, 0, buffer, 0, pixels.length);

			Gfx.mono(buffer);
			Gfx.edge(buffer, screenWidth, screenHeight);

			Gfx.blend(pixels, buffer); // pixels as magnitud

			break;
		default:
			break;
		}

		optimizeAttributes();
		imagePostproces();
		generatePALView();
	}

	protected void processContrast() {
		// contrast correction
		switch (config.high_contrast) {
		case HE:
			Gfx.HE(pixels);
			break;
		case CLAHE:
			Gfx.CLAHE(pixels, 8, config.details, screenWidth, screenHeight);
			break;
		case SWAHE:
			Gfx.SWAHE(pixels, config.window_size, config.details, screenWidth, screenHeight);
			break;
		default:
			break;
		}
	}

	protected void generatePALView() {
		if (config.pal_view) {
			final BufferedImage crt = new BufferedImage(PALcodec.WIDTH, PALcodec.HEIGHT, BufferedImage.TYPE_3BYTE_BGR);
			final byte[] data = ((DataBufferByte) crt.getRaster().getDataBuffer()).getData();

			PALcodec.encodeYC(image.getWidth(), image.getHeight(), pixels, config.bw);
			PALcodec.decodeYC(data, config.bw);

			image = Gfx.byteArrayToBGRImage(data, PALcodec.WIDTH, PALcodec.HEIGHT);
		}
	}

	protected abstract void imagePostproces();

	protected void setupPalette() {
		if (colorAlg == NEAREST_COLOR.MAHALANOBIS)
			coefficients = Gfx.buildPaletteMahalanobisMetric(palette);
	}

	protected void imageDithering() {
		switch (config.dither_alg) {
		case ADAPTIVE:
			adaptiveDithering();
			break;
		case BAYER2x2, BAYER4x4, BAYER8x8, BAYER16x16, BLUE8x8, BLUE16x16:
			Gfx.bayerDithering(pixels, palette, getColorBitDepth(), config);
			break;
		case NOISE:
			Gfx.downsampling(pixels, getColorBitDepth(), config.error_threshold);
			break;
		default:
			Gfx.errorDiffuseDithering(pixels, palette, config);
		}
	}

	protected int getUsedColors() {
		return palette.length;
	}

	protected final int getColorIndex(final int r, final int g, final int b) {
		if (colorAlg == NEAREST_COLOR.MAHALANOBIS)
			return Gfx.getMahalanobisColorIndex(palette, coefficients, r, g, b);
		else
			return Gfx.getColorIndex(colorAlg, palette, r, g, b);
	}

	protected final float getDistance(final int r0, final int g0, final int b0, final int r1, final int g1,
			final int b1) {
		if (colorAlg == NEAREST_COLOR.MAHALANOBIS)
			return Gfx.getMahalanobisDistance(b0, g0, r0, b1, g1, r1, coefficients);
		else
			return Gfx.getDistance(colorAlg, b0, g0, r0, b1, g1, r1);
	}

	public void savePreview(final String exportFileName) {
		try {
			final BufferedImage img = config.pal_view
					? Gfx.scaleImage(image, screenWidth, screenHeight, config.preserve_aspect)
					: image;

			ImageIO.write(img, "jpg", new File(exportFileName + ".jpg"));
		} catch (final IOException e) {
			e.printStackTrace();
		}
	}

	public void setRunner(final AbstractRendererRunner runner) {
		this.runner = runner;
	}
}