package org.jadv.server.adapter.socket;

/** In-process test connection after protocol negotiation, before the next request. */
public final class NegotiatedSocket extends AccountSocket.State {
    /** @param token current credential or empty for a new connection
     * @param offer whether login offered a takeover */
    public NegotiatedSocket(String token,boolean offer) {
        this.ready=true;
        this.token=token;
        this.offer=offer;
    }

    /** @return credential retained after the last operation */
    public String token() { return token; }

    /** @return whether takeover still awaits confirmation */
    public boolean offered() { return offer; }
}
