package com.codehub.app.codesu;

/** Resultado de la solicitud privilegiada de borrado de caché. */
oneway interface ICacheClearCallback {
    void onComplete(String packageName, String error);
    void onRequestClear(String packageName);
}
