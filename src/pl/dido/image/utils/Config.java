package pl.dido.image.utils;

abstract public class Config implements Cloneable {

	public enum FILTER {
		NONE, LOWPASS, SHARPEN, EMBOSS, EDGES_BLEND;
	}

	public enum HIGH_CONTRAST {
		HE, SWAHE, NONE, CLAHE;
	}

	public enum DITHERING {
		NONE, FLOYDS, ATKINSON, NOISE, BAYER2x2, BAYER4x4, BAYER8x8, BAYER16x16, BLUE8x8, BLUE16x16, ADAPTIVE
	};

	public enum NEAREST_COLOR {
		EUCLIDEAN, PERCEPTED, LUMA_WEIGHTED, CHROMA_WEIGHTED, MAHALANOBIS
	};

	public boolean preserve_aspect;
	public boolean pal_view;
	
	public boolean smooth_palette;
	public boolean bw;
	
	public HIGH_CONTRAST high_contrast;
	public int window_size;

	public int details;
	public int error_threshold;
	
	public int posterize_level;

	public static String export_path;
	public FILTER filter;

	public float lowpass_gain;
	public boolean denoise;

	public DITHERING dither_alg;
	public NEAREST_COLOR color_alg;
	
	public boolean predithering;
	
	public boolean allow_luminance_distance;
	public boolean allow_palette_distance;

	public Config() {
		dither_alg = DITHERING.ATKINSON;
		color_alg = NEAREST_COLOR.PERCEPTED;

		preserve_aspect = false;
		bw = false;
		smooth_palette = true;

		high_contrast = HIGH_CONTRAST.NONE;
		window_size = 40;

		details = 3;
		export_path = "export";

		pal_view = true;
		filter = FILTER.NONE;

		error_threshold = 0;
		allow_luminance_distance = true;
		
		allow_palette_distance = false;
		posterize_level = 0;

		lowpass_gain = 1.1f;
		denoise = false;
	}

	public abstract int getScreenWidth();
	public abstract int getScreenHeight();

	public int getWindowHeight() {
		return 450;
	}

	public int getWindowWidth() {
		return getWindowHeight() * 4 / 3;
	}

	public String getConfigString() {
		String configString = "";

		switch (dither_alg) {
		case ATKINSON:
			configString += "apple ";
			break;
		case FLOYDS:
			configString += "floyds ";
			break;
		case NOISE:
			configString += "noise ";
			break;
		case BAYER2x2:
		case BAYER4x4:
		case BAYER8x8:
		case BAYER16x16:
			configString += "bayer ";
			break;
		case BLUE8x8:
		case BLUE16x16:
			configString += "blue ";
			break;
		case ADAPTIVE:
			configString += "adaptive ";
			break;
		default:
			break;
		}

		switch (high_contrast) {
		case HE:
			configString += "HE ";
			break;
		case CLAHE:
			configString += "CLAHE D" + this.details + " ";
			break;
		case SWAHE:
			configString += "SWAHE W" + this.window_size + " D" + this.details + " ";
		default:
			break;
		}

		switch (color_alg) {
		case EUCLIDEAN:
			configString += "euclidean ";
			break;
		case LUMA_WEIGHTED:
			configString += "luma ";
			break;
		case PERCEPTED:
			configString += "percepted ";
			break;
		case CHROMA_WEIGHTED:
			configString += "chroma ";
			break;
		case MAHALANOBIS:
			configString += "palette ";
			break;
		default:
			break;
		}

		switch (filter) {
		case EDGES_BLEND:
			configString += "edge ";
			break;
		case EMBOSS:
			configString += "emboss ";
			break;
		case LOWPASS:
			configString += "lowpass ";
			break;
		case NONE:
			break;
		case SHARPEN:
			configString += "sharpen ";
			break;
		}
		
		if (posterize_level > 0)
			configString += "P" + posterize_level + " ";
	
		configString += denoise ? "denoiser " : "";
		return configString;
	}

	@Override
	public Object clone() throws CloneNotSupportedException {
		return super.clone();
	}
}