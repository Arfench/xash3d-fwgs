package su.xash.engine;

import android.annotation.SuppressLint;
import android.content.pm.ActivityInfo;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings.Secure;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

import su.xash.engine.util.AndroidBug5497Workaround;

import java.util.Arrays;
import java.util.List;

public class XashActivity extends SDLActivity {
	private boolean mUseVolumeKeys;
	private String mPackageName;
	private static final String TAG = "XashActivity";

	// In-game MOTD WebView overlay
	private FrameLayout mWebViewContainer;
	private WebView mWebView;
	private volatile boolean mWebViewVisible;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);

		setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			//getWindow().addFlags(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES);
			getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		}

		AndroidBug5497Workaround.assistActivity(this);
	}

	@Override
	public void onDestroy() {
		if (mWebView != null) {
			mWebView.stopLoading();
			mWebView.destroy();
			mWebView = null;
		}
		mWebViewContainer = null;

		super.onDestroy();

		// Now that we don't exit from native code, we need to exit here, resetting
		// application state (actually global variables that we don't cleanup on exit)
		//
		// When the issue with global variables will be resolved, remove that exit() call
		System.exit(0);
	}

	@Override
	protected String[] getLibraries() {
		return new String[]{"SDL2", "xash"};
	}

	@SuppressLint("HardwareIds")
	private String getAndroidID() {
		return Secure.getString(getContentResolver(), Secure.ANDROID_ID);
	}

	@SuppressLint("ApplySharedPref")
	private void saveAndroidID(String id) {
		getSharedPreferences("xash_preferences", MODE_PRIVATE).edit().putString("xash_id", id).commit();
	}

	private String loadAndroidID() {
		return getSharedPreferences("xash_preferences", MODE_PRIVATE).getString("xash_id", "");
	}

	/**
	 * Creates the WebView overlay on the UI thread. Untrusted HTML comes from a
	 * game server, so file/content access, file-url cross-origin access and
	 * JavaScript bridges stay disabled; navigation is limited to http/https.
	 */
	private static final String MOTD_LOG = "/storage/emulated/0/xash/motd_debug.log";

	private void motdLog(String msg) {
		Log.i(TAG, "MOTD: " + msg);
		try {
			java.io.FileOutputStream fos = new java.io.FileOutputStream(MOTD_LOG, true);
			fos.write((new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + " " + msg + "\n").getBytes("UTF-8"));
			fos.close();
		} catch (Throwable t) {
		}
	}

	@SuppressWarnings("deprecation")
	private void createWebViewOverlay() {
		ViewGroup root = findViewById(android.R.id.content);
		motdLog("createWebViewOverlay root=" + root + " existing=" + mWebViewContainer);
		if (root == null || mWebViewContainer != null) {
			return;
		}

		FrameLayout container = new FrameLayout(this);
		container.setBackgroundColor(Color.BLACK);
		container.setVisibility(View.GONE);

		WebView webView = new WebView(this);
		WebSettings settings = webView.getSettings();
		settings.setJavaScriptEnabled(true);
		settings.setDomStorageEnabled(true);
		settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
		settings.setAllowFileAccess(false);
		settings.setAllowContentAccess(false);
		settings.setAllowFileAccessFromFileURLs(false);
		settings.setAllowUniversalAccessFromFileURLs(false);
		settings.setSupportMultipleWindows(false);
		settings.setGeolocationEnabled(false);
		settings.setSaveFormData(false);
		settings.setMediaPlaybackRequiresUserGesture(true);
		settings.setBuiltInZoomControls(false);
		webView.setBackgroundColor(Color.BLACK);

		webView.setWebViewClient(new WebViewClient() {
			private boolean isAllowed(Uri uri) {
				if (uri == null) return false;
				String scheme = uri.getScheme();
				return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || "about".equalsIgnoreCase(scheme);
			}

			@Override
			public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
				return !isAllowed(request.getUrl());
			}

			@Override
			public boolean shouldOverrideUrlLoading(WebView view, String url) {
				return !isAllowed(Uri.parse(url));
			}

			@Override
			public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
				motdLog("onPageStarted " + url);
			}

			@Override
			public void onPageFinished(WebView view, String url) {
				motdLog("onPageFinished " + url + " title=" + view.getTitle());
			}

			@Override
			public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
				motdLog("onReceivedError " + request.getUrl() + " code=" + error.getErrorCode() + " " + error.getDescription());
			}

			@Override
			public void onReceivedHttpError(WebView view, WebResourceRequest request, android.webkit.WebResourceResponse errorResponse) {
				motdLog("onReceivedHttpError " + request.getUrl() + " status=" + errorResponse.getStatusCode());
			}

			@Override
			public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler, android.net.http.SslError error) {
				motdLog("onReceivedSslError " + error.getUrl() + " primary=" + error.getPrimaryError());
				handler.proceed();
			}
		});
		webView.setWebChromeClient(new WebChromeClient() {
			@Override
			public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
				motdLog("console " + cm.messageLevel() + " " + cm.message() + " @" + cm.lineNumber());
				return true;
			}

			@Override
			public void onProgressChanged(WebView view, int newProgress) {
				if (newProgress == 100) {
					motdLog("progress 100 " + view.getUrl());
				}
			}
		});

		container.addView(webView, new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		TextView close = new TextView(this);
		close.setText("CLOSE MOTD");
		close.setTextColor(Color.WHITE);
		close.setTextSize(14.0f);
		close.setPadding(24, 12, 24, 12);
		close.setBackgroundColor(0x99000000);
		close.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				hideMOTDWebView();
			}
		});

		FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		closeParams.gravity = Gravity.TOP | Gravity.END;
		closeParams.topMargin = 16;
		closeParams.rightMargin = 16;
		container.addView(close, closeParams);

		root.addView(container, new FrameLayout.LayoutParams(
			ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		mWebViewContainer = container;
		mWebView = webView;
	}

	// Called from native code through JNI (game thread)
	public void showMOTDWebView(final String html) {
		if (html == null || html.isEmpty()) {
			return;
		}

		motdLog("show len=" + html.length() + " html=[" + html + "]");
		mWebViewVisible = true;
		runOnUiThread(new Runnable() {
			@Override
			public void run() {
				createWebViewOverlay();
				if (!mWebViewVisible || mWebView == null || mWebViewContainer == null) {
					return;
				}
				String trimmed = html.trim();
				mWebView.stopLoading();
				if (trimmed.regionMatches(true, 0, "http://", 0, 7) || trimmed.regionMatches(true, 0, "https://", 0, 8)) {
					motdLog("loadUrl " + trimmed);
					mWebView.loadUrl(trimmed);
				} else {
					motdLog("loadDataWithBaseURL len=" + html.length());
					mWebView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
				}
				mWebViewContainer.bringToFront();
				mWebViewContainer.setVisibility(View.VISIBLE);
			}
		});
	}

	// Called from native code through JNI, or by the overlay close button
	public void hideMOTDWebView() {
		mWebViewVisible = false;
		runOnUiThread(new Runnable() {
			@Override
			public void run() {
				if (mWebViewContainer != null) {
					mWebViewContainer.setVisibility(View.GONE);
				}
				if (mWebView != null) {
					mWebView.stopLoading();
					mWebView.loadUrl("about:blank");
				}
			}
		});
	}

	// Called from native code through JNI to poll the overlay state
	public boolean isMOTDWebViewVisible() {
		return mWebViewVisible;
	}

	@Override
	public String getCallingPackage() {
		if (mPackageName != null) {
			return mPackageName;
		}

		return super.getCallingPackage();
	}

	private AssetManager getAssets(boolean isEngine) {
		AssetManager am = null;

		if (isEngine) {
			am = getAssets();
		} else {
			try {
				am = getPackageManager().getResourcesForApplication(getCallingPackage()).getAssets();
			} catch (Exception e) {
				Log.e(TAG, "Unable to load mod assets!");
				e.printStackTrace();
			}
		}

		return am;
	}

	private String[] getAssetsList(boolean isEngine, String path) {
		AssetManager am = getAssets(isEngine);

		try {
			return am.list(path);
		} catch (Exception e) {
			e.printStackTrace();
		}

		return new String[]{};
	}

	@Override
	public boolean dispatchKeyEvent(KeyEvent event) {
		if (SDLActivity.mBrokenLibraries) {
			return false;
		}

		int keyCode = event.getKeyCode();
		if (mWebViewVisible && keyCode == KeyEvent.KEYCODE_BACK) {
			if (event.getAction() == KeyEvent.ACTION_UP) {
				hideMOTDWebView();
			}
			return true;
		}

		if (!mUseVolumeKeys) {
			if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_CAMERA || keyCode == KeyEvent.KEYCODE_ZOOM_IN || keyCode == KeyEvent.KEYCODE_ZOOM_OUT) {
				return false;
			}
		}

		return getWindow().superDispatchKeyEvent(event);
	}

	// TODO: REMOVE LATER, temporary launchers support?
	@Override
	protected String[] getArguments() {
		String gamedir = getIntent().getStringExtra("gamedir");
		if (gamedir == null) gamedir = "valve";
		nativeSetenv("XASH3D_GAME", gamedir);

		String gamelibdir = getIntent().getStringExtra("gamelibdir");
		if (gamelibdir != null) nativeSetenv("XASH3D_GAMELIBDIR", gamelibdir);

		String pakfile = getIntent().getStringExtra("pakfile");
		if (pakfile != null) nativeSetenv("XASH3D_EXTRAS_PAK2", pakfile);

		String basedir = getIntent().getStringExtra("basedir");
		if (basedir != null) {
			nativeSetenv("XASH3D_BASEDIR", basedir);
		} else {
			String rootPath = Environment.getExternalStorageDirectory().getAbsolutePath() + "/xash";
			nativeSetenv("XASH3D_BASEDIR", rootPath);
		}

		mUseVolumeKeys = getIntent().getBooleanExtra("usevolume", false);
		mPackageName = getIntent().getStringExtra("package");

		String[] env = getIntent().getStringArrayExtra("env");
		if (env != null) {
			for (int i = 0; i < env.length; i += 2)
				nativeSetenv(env[i], env[i + 1]);
		}

		String argv = getIntent().getStringExtra("argv");
		if (argv == null) argv = "-console -log";

		// stupid check but should be enough
		if (argv.indexOf(" -dll ") < 0 && gamelibdir == null) {
			// mobile_hacks hlsdk-portable branch allows us to have few more mods
			final List<String> mobile_hacks_gamedirs = Arrays.asList(new String[]{
				"aom", "bdlands", "biglolly", "bshift", "caseclosed",
				"hl_urbicide", "induction", "redempt", "secret",
				"sewer_beta", "tot", "vendetta" });

			if (mobile_hacks_gamedirs.contains(gamedir))
				argv += " -dll @hl";
		}

		return argv.split(" ");
	}
}
