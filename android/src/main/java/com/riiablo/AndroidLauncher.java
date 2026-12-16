package com.riiablo;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.LifecycleListener;
import com.badlogic.gdx.backends.android.AndroidApplication;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.badlogic.gdx.files.FileHandle;
import com.riiablo.cvar.Cvar;
import com.riiablo.cvar.CvarStateAdapter;

public class AndroidLauncher extends AndroidApplication {
  private final AndroidDocuments documents = new AndroidDocuments(this);

  @Override protected void onActivityResult(int code, int result, android.content.Intent data) {
    super.onActivityResult(code, result, data);
    documents.result(code, result, data);
  }

  @Override protected void onDestroy() {
    documents.dispose();
    super.onDestroy();
  }

  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    AndroidApplicationConfiguration config = new AndroidApplicationConfiguration();
    config.useAccelerometer        = false;
    config.useGyroscope            = false;
    config.useCompass              = false;
    config.useRotationVectorSensor = false;
    config.maxSimultaneousSounds   = 16;

    FileHandle home = new FileHandle(SetupActivity.home(this));
    FileHandle saves = new FileHandle(SetupActivity.root(this)).child("Save");
    final Client client = new Client(home, saves, 360);
    client.setDocuments(documents);
    config.useImmersiveMode = true;
    initialize(client, config);

    CvarStateAdapter<Boolean> status = new CvarStateAdapter<Boolean>() {
      @Override
      public void onChanged(Cvar<Boolean> cvar, Boolean from, final Boolean to) {
        getHandler().post(new Runnable() {
          @Override
          public void run() {
            if (to.booleanValue()) {
              getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            } else {
              getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
            }
          }
        });
      }
    };
    Cvars.Client.Display.StatusBar.addStateListener(status);

    final View content = findViewById(android.R.id.content);
    final ViewTreeObserver.OnGlobalLayoutListener globalLayoutListener = new ViewTreeObserver.OnGlobalLayoutListener() {
      @Override
      public void onGlobalLayout() {
        Rect visibleDisplayFrame = new Rect();
        getWindow().getDecorView().getWindowVisibleDisplayFrame(visibleDisplayFrame);
        if (android.os.Build.VERSION.SDK_INT >= 28) fitSurface(content);
        int height = Math.max(0, content.getHeight() - visibleDisplayFrame.height());
        postRunnable(() -> client.updateScreenBounds(0, height, 0, 0));
      }
    };
    content.getViewTreeObserver().addOnGlobalLayoutListener(globalLayoutListener);
    Gdx.app.addLifecycleListener(new LifecycleListener() {
      @Override
      public void pause() {}

      @Override
      public void resume() {}

      @Override
      public void dispose() {
        Cvars.Client.Display.StatusBar.removeStateListener(status);
        runOnUiThread(() -> {
          ViewTreeObserver observer = content.getViewTreeObserver();
          if (observer.isAlive()) observer.removeOnGlobalLayoutListener(globalLayoutListener);
        });
      }
    });
  }

  // Fit the GL surface itself so touch input, HUD and menus use the same coordinate origin.
  @android.annotation.TargetApi(28)
  private static void fitSurface(View content) {
    android.view.WindowInsets insets = content.getRootWindowInsets();
    if (insets == null) return;
    android.view.DisplayCutout cutout = insets.getDisplayCutout();
    int l = 0, t = 0, r = 0, b = 0;
    if (cutout != null) {
      l = cutout.getSafeInsetLeft();
      t = cutout.getSafeInsetTop();
      r = cutout.getSafeInsetRight();
      b = cutout.getSafeInsetBottom();
    }
    if (android.os.Build.VERSION.SDK_INT >= 29) {
      android.graphics.Insets gestures = insets.getMandatorySystemGestureInsets();
      l = Math.max(l, gestures.left);
      t = Math.max(t, gestures.top);
      r = Math.max(r, gestures.right);
      b = Math.max(b, gestures.bottom);
    }
    int[] origin = new int[2];
    content.getLocationInWindow(origin);
    View root = content.getRootView();
    l = Math.max(0, l - origin[0]);
    t = Math.max(0, t - origin[1]);
    r = Math.max(0, r - (root.getWidth() - origin[0] - content.getWidth()));
    b = Math.max(0, b - (root.getHeight() - origin[1] - content.getHeight()));
    if (l + r < content.getWidth() && t + b < content.getHeight()
        && (content.getPaddingLeft() != l || content.getPaddingTop() != t
            || content.getPaddingRight() != r || content.getPaddingBottom() != b))
      content.setPadding(l, t, r, b);
  }
}
