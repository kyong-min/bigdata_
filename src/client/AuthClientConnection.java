package client;

import interface_.AuthService;
import interface_.RmiClientSockets;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;

final class AuthClientConnection {
    private AuthClientConnection() {
    }

    static AuthService connect() throws RemoteException, NotBoundException {
        var registry = LocateRegistry.getRegistry(
                AuthService.HOST, AuthService.REGISTRY_PORT, new RmiClientSockets());
        if (registry.lookup(AuthService.BINDING) instanceof AuthService service) {
            return service;
        }
        throw new RemoteException("Unexpected authentication service binding.");
    }
}
