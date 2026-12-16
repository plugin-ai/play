package earth.plugin.android;

import android.app.Activity;
import android.content.Context;
import android.os.CancellationSignal;
import android.util.Log;
import androidx.core.content.ContextCompat;
import androidx.credentials.*;
import androidx.credentials.exceptions.*;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;


final class NativeGoogleCredential {
    static void choose(Activity activity, String audience, GoogleSignInFlow flow) {
        CredentialManager manager = CredentialManager.create(activity.getApplicationContext());
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(new GetSignInWithGoogleOption.Builder(audience).build()).build();
        CancellationSignal signal = new CancellationSignal();
        flow.onCancel(signal::cancel);
        manager.getCredentialAsync(activity, request, signal, ContextCompat.getMainExecutor(activity),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    public void onResult(GetCredentialResponse response) {
                        Credential credential = response.getCredential();
                        if (!(credential instanceof CustomCredential) ||
                                !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
                            flow.pickerFailed(false);
                            return;
                        }
                        String token;
                        try { token = GoogleIdTokenCredential.createFrom(credential.getData()).getIdToken(); }
                        catch (Exception invalidCredential) {
                            flow.pickerFailed(false);
                            return;
                        }
                        flow.credential(token);
                    }
                    public void onError(GetCredentialException error) {
                        flow.pickerFailed(error instanceof GetCredentialCancellationException);
                    }
                });
    }

    static void clear(Context context) {
        CredentialManager.create(context.getApplicationContext()).clearCredentialStateAsync(
                new ClearCredentialStateRequest(), null, ContextCompat.getMainExecutor(context),
                new CredentialManagerCallback<Void, ClearCredentialException>() {
                    public void onResult(Void ignored) {}
                    public void onError(ClearCredentialException error) {
                        Log.w("PluginIdentity", "Credential provider state clear failed: " + error.getClass().getSimpleName());
                    }
                });
    }
}
