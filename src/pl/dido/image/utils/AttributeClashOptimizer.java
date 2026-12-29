package pl.dido.image.utils;

import java.util.ArrayList;
import java.util.List;
import pl.dido.image.utils.Config.NEAREST_COLOR;

public class AttributeClashOptimizer {

	public static void optimize(final byte[] pixels, final float[] edgeMagnitude, final int[][] palette,
			final NEAREST_COLOR colorAlg, final int width, final int height, final int cellW, final int cellH,
			final int maxCellColors, final int[] sharedColors) {

		final int width3 = width * 3;
		final int numShared = (sharedColors != null) ? sharedColors.length : 0;
		final int localSlots = maxCellColors - numShared;

		if (localSlots <= 0)
			return;

		// Iteracja po kafelkach (np. 8x8 lub 4x8)
		for (int by = 0; by < height; by += cellH) {
			for (int bx = 0; bx < width; bx += cellW) {

				final int maxY = Math.min(by + cellH, height);
				final int maxX = Math.min(bx + cellW, width);

				// 1. Zbieramy ważność kolorów w kafelku (krawędzie Sobela podbijają wagę
				// detali)
				final float[] importance = new float[palette.length];
				for (int y = by; y < maxY; y++) {
					
					final int rowOffset = y * width3;
					final int magRow = y * width;

					for (int x = bx; x < maxX; x++) {
						final int pyx = rowOffset + x * 3;
						
						// Format BufferedImage.TYPE_3BYTE_BGR
						final int r = pixels[pyx] & 0xff;
						final int g = pixels[pyx + 1] & 0xff;
						final int b = pixels[pyx + 2] & 0xff;

						final int bestIdx = Gfx.getColorIndex(colorAlg, palette, r, g, b);
						final float mag = (edgeMagnitude != null) ? edgeMagnitude[magRow + x] : 0.0f;
						
						// Waga: 1.0 dla tła, do +10.0 dla silnych konturów i drobnych detali
						importance[bestIdx] += 1.0f + (mag * 0.04f);
					}
				}

				// Wybieramy max 6 najistotniejszych kandydatów, aby zachować wysoką szybkość
				final List<Integer> candidates = getTopCandidates(importance, sharedColors, 6);

				// 2. Wybieramy kombinację kolorów lokalnych, która daje najmniejszy sumaryczny
				// błąd w bloku
				final int[] bestSubPalette = findOptimalCombination(pixels, edgeMagnitude, palette, colorAlg, width, bx,
						by, maxX, maxY, sharedColors, candidates, localSlots);

				// 3. Przypisujemy pikselom w kafelku najbliższy kolor wyłącznie z wybranej
				// podpalety
				for (int y = by; y < maxY; y++) {
					final int rowOffset = y * width3;
					
					for (int x = bx; x < maxX; x++) {
						final int pyx = rowOffset + x * 3;
						
						final int r = pixels[pyx] & 0xff;
						final int g = pixels[pyx + 1] & 0xff;
						final int b = pixels[pyx + 2] & 0xff;

						final int chosenIdx = getNearestFromSubPalette(colorAlg, palette, bestSubPalette, r, g, b);

						pixels[pyx] = (byte) palette[chosenIdx][0];
						pixels[pyx + 1] = (byte) palette[chosenIdx][1];
						pixels[pyx + 2] = (byte) palette[chosenIdx][2];
					}
				}
			}
		}
	}

	private static List<Integer> getTopCandidates(final float[] importance, final int[] shared, final int limit) {
		
		final List<Integer> list = new ArrayList<>();
		final boolean[] excluded = new boolean[importance.length];
		
		if (shared != null)
			for (final int s : shared)
				excluded[s] = true;

		for (int k = 0; k < limit; k++) {
			int best = -1;
			float maxVal = 0.0f;
			
			for (int i = 0; i < importance.length; i++)
				if (!excluded[i] && !list.contains(i) && importance[i] > maxVal) {
					maxVal = importance[i];
					best = i;
				}
			
			if (best != -1)
				list.add(best);
		}
		
		return list;
	}

	private static int[] findOptimalCombination(final byte[] pixels, final float[] edgeMag, final int[][] palette,
			final NEAREST_COLOR alg, final int width, final int bx, final int by, final int maxX, final int maxY,
			final int[] shared, final List<Integer> candidates, final int localSlots) {

		final int numShared = (shared != null) ? shared.length : 0;
		final int slotsToFill = Math.min(localSlots, candidates.size());
		final int[] currentSub = new int[numShared + slotsToFill];
		
		if (shared != null)
			System.arraycopy(shared, 0, currentSub, 0, numShared);

		// Jeśli kandydatów jest <= niż dostępnych miejsc, bierzemy wszystkich
		if (candidates.size() <= localSlots) {
			for (int i = 0; i < slotsToFill; i++)
				currentSub[numShared + i] = candidates.get(i);
			
			return currentSub;
		}

		final int[] bestSub = new int[currentSub.length];
		final float[] minError = { Float.MAX_VALUE };

		// Rekurencyjne sprawdzanie kombinacji (np. 2 z 6 dla Hires lub 3 z 6 dla
		// Multicolor)
		searchCombinations(candidates, 0, 0, slotsToFill, numShared, currentSub, bestSub, minError, pixels, edgeMag,
				palette, alg, width, bx, by, maxX, maxY);

		return bestSub;
	}

	private static void searchCombinations(final List<Integer> candidates, final int startIdx, final int depth,
			final int maxDepth, final int offset, final int[] currentSub, final int[] bestSub, final float[] minError,
			final byte[] pixels, final float[] edgeMag, final int[][] palette, final NEAREST_COLOR alg, final int width,
			final int bx, final int by, final int maxX, final int maxY) {

		if (depth == maxDepth) {
			final float err = evaluateBlockError(pixels, edgeMag, palette, alg, width, bx, by, maxX, maxY, currentSub);
			
			if (err < minError[0]) {
				minError[0] = err;
				System.arraycopy(currentSub, 0, bestSub, 0, currentSub.length);
			}
			
			return;
		}

		for (int i = startIdx; i <= candidates.size() - (maxDepth - depth); i++) {
			currentSub[offset + depth] = candidates.get(i);
			searchCombinations(candidates, i + 1, depth + 1, maxDepth, offset, currentSub, bestSub, minError, pixels,
					edgeMag, palette, alg, width, bx, by, maxX, maxY);
		}
	}

	private static float evaluateBlockError(final byte[] pixels, final float[] edgeMag, final int[][] palette,
			final NEAREST_COLOR alg, final int width, final int bx, final int by, final int maxX, final int maxY,
			final int[] subPalette) {

		float totalError = 0.0f;
		final int width3 = width * 3;

		for (int y = by; y < maxY; y++) {
			final int rowOffset = y * width3;
			final int magRow = y * width;

			for (int x = bx; x < maxX; x++) {
				final int pyx = rowOffset + x * 3;

				final int r = pixels[pyx] & 0xff;
				final int g = pixels[pyx + 1] & 0xff;
				final int b = pixels[pyx + 2] & 0xff;

				float bestDist = Float.MAX_VALUE;
				for (final int colorIdx : subPalette) {

					final int[] c = palette[colorIdx];
					final float dist = Gfx.getDistance(alg, r, g, b, c[2], c[1], c[0]);
					
					if (dist < bestDist)
						bestDist = dist;
				}

				final float weight = (edgeMag != null) ? (1.0f + edgeMag[magRow + x] * 0.04f) : 1.0f;
				totalError += bestDist * weight;
			}
		}

		return totalError;
	}

	private static int getNearestFromSubPalette(final NEAREST_COLOR alg, final int[][] fullPalette,
			final int[] subIndices, final int r, final int g, final int b) {

		int bestIdx = subIndices[0];
		float minDist = Float.MAX_VALUE;

		for (final int idx : subIndices) {
			final int[] c = fullPalette[idx];

			final float dist = Gfx.getDistance(alg, r, g, b, c[0], c[1], c[2]);
			if (dist < minDist) {
				minDist = dist;
				bestIdx = idx;
			}
		}

		return bestIdx;
	}
}