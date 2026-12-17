// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.english;

import helium314.keyboard.latin.common.InputPointers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Test base that keeps track of words the main dictionary and user history know.
 *
 * isValidSuggestionWord intentionally has no @Override so the tests also compile
 * against 9198879b, where EnglishModelEnvironment has no word-lookup method.
 */
public class TestEnglishModelEnvironment implements EnglishModelEnvironment {
    private final Set<String> mMainWords = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> mUserHistoryWords = Collections.synchronizedSet(new HashSet<>());
    private final List<String> mWordQueries = Collections.synchronizedList(new ArrayList<>());
    private final List<String> mWordQueryThreads = Collections.synchronizedList(new ArrayList<>());

    public void setMainWords(String... words) {
        mMainWords.clear();
        mMainWords.addAll(Arrays.asList(words));
    }

    public void setUserHistoryWords(String... words) {
        mUserHistoryWords.clear();
        mUserHistoryWords.addAll(Arrays.asList(words));
    }

    public boolean isValidSuggestionWord(final String word) {
        mWordQueries.add(word);
        mWordQueryThreads.add(Thread.currentThread().getName());
        return mMainWords.contains(word) || mUserHistoryWords.contains(word);
    }

    public List<String> getWordQueries() {
        synchronized (mWordQueries) {
            return new ArrayList<>(mWordQueries);
        }
    }

    public List<String> getWordQueryThreads() {
        synchronized (mWordQueryThreads) {
            return new ArrayList<>(mWordQueryThreads);
        }
    }

    @Override
    public CharSequence textBeforeCursor(final int maxChars) {
        return null;
    }

    @Override
    public boolean isZhuyinActive() {
        return false;
    }

    @Override
    public boolean isComposingWord() {
        return false;
    }

    @Override
    public List<ModelTapPoint> mapTaps(final InputPointers pointers) {
        return Collections.emptyList();
    }

    @Override
    public void onEnglishModelWordsReady() {}
}
