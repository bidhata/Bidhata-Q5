package org.bidhata.player;

/**
 * Last.fm API credentials for this app.
 *
 * TODO(owner): Last.fm only accepts scrobbles from a registered app. Create one at
 *   https://www.last.fm/api/account/create  (any name, e.g. "Bidhata Player"; no callback URL needed)
 * and paste the "API key" and "Shared secret" below. Until both are filled in, the Last.fm
 * switch stays disabled and the scrobbling screen says why. ListenBrainz needs nothing here:
 * each user pastes their own token from https://listenbrainz.org/settings/ in the app.
 *
 * Note: anything in an APK can be read back out of it. That is normal for Last.fm desktop and
 * mobile players; just don't reuse this key for anything else.
 */
final class ScrobbleKeys {
    private ScrobbleKeys() { }

    // TODO(owner): your Last.fm API key (32 hex characters)
    static final String LASTFM_API_KEY = "";
    // TODO(owner): your Last.fm shared secret (32 hex characters)
    static final String LASTFM_API_SECRET = "";

    static boolean haveLastFm() { return !LASTFM_API_KEY.isEmpty() && !LASTFM_API_SECRET.isEmpty(); }
}
