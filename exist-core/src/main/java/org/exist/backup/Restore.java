/*
 * eXist-db Open Source Native XML Database
 * Copyright (C) 2001 The eXist-db Authors
 *
 * info@exist-db.org
 * http://www.exist-db.org
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 */
package org.exist.backup;

import org.exist.EXistException;
import org.exist.backup.restore.AppRestoreUtils;
import org.exist.backup.restore.RestoreHandler;
import org.exist.backup.restore.listener.RestoreListener;
import org.exist.security.Account;
import org.exist.security.PermissionDeniedException;
import org.exist.security.SecurityManager;
import org.exist.security.internal.Password;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.util.EXistInputSource;
import org.exist.util.FileUtils;
import org.exist.util.XMLReaderPool;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Restore.java.
 *
 * @author <a href="mailto:adam@exist-db.org">Adam Retter</a>
 * @author  Wolfgang Meier
 */
public class Restore {

    private static final byte[] ZIP_FILE_MAGIC_NUMBER = {0x50, 0x4B, 0x03, 0x04};

    public void restore(final DBBroker broker, @Nullable final Txn transaction, final String newAdminPass, final Path f,
                        final RestoreListener listener, final boolean overwriteApps) throws EXistException, IOException, SAXException, PermissionDeniedException {
        
        //set the admin password
        if (newAdminPass != null) {
            setAdminCredentials(broker, newAdminPass);
        }

        //get the backup descriptors, can be more than one if it was an incremental backup
        final BackupPlan plan = getBackupDescriptors(f);
        final Deque<BackupDescriptor> descriptors = plan.restoreQueue();

        final Set<String> appsToSkip = overwriteApps ? Collections.emptySet() : AppRestoreUtils.checkApps(broker, descriptors);

        // Count from roots only: each root's getNumberOfFiles() recursively covers its entire subtree,
        // so summing only roots avoids double-counting the pre-queued /db/system hierarchy while still
        // including arbitrary collections like /db/apps that are not pre-queued.
        long totalNrOfFiles = 0;
        for (final BackupDescriptor root : plan.roots()) {
            totalNrOfFiles += root.getNumberOfFiles();
        }

        // continue restore
        final XMLReaderPool parserPool = broker.getBrokerPool().getParserPool();
        XMLReader reader = null;
        try {
            reader = parserPool.borrowXMLReader();
            listener.started(totalNrOfFiles);

            while(!descriptors.isEmpty()) {
                final BackupDescriptor descriptor = descriptors.pop();
                if (appsToSkip.contains(descriptor.getSymbolicPath())) {
                    listener.skipResources("Skipping app path " + descriptor.getSymbolicPath() + ". Newer version " +
                            "is already installed.", descriptor.getNumberOfFiles());
                } else {
                    final EXistInputSource is = descriptor.getInputSource();
                    is.setEncoding(UTF_8.displayName());

                    final RestoreHandler handler = new RestoreHandler(broker, transaction, descriptor, listener, appsToSkip);

                    reader.setContentHandler(handler);
                    reader.parse(is);
                }
            }

        } finally {
            listener.finished();

            if (reader != null) {
                parserPool.returnXMLReader(reader);
            }
        }
    }
    
    private record BackupPlan(Deque<BackupDescriptor> restoreQueue, List<BackupDescriptor> roots) {}

    private BackupPlan getBackupDescriptors(Path contents) throws IOException {
        final Deque<BackupDescriptor> descriptors = new ArrayDeque<>();
        final List<BackupDescriptor> roots = new ArrayList<>();

        do {

            final BackupDescriptor bd = getBackupDescriptor(contents);
            descriptors.push(bd);
            roots.add(bd);

            // check if the /db/system collection is in the backup. This must be processed before other /db collections
            //TODO : find a way to make a correspondence with DBRoker's named constants
            final BackupDescriptor sysDescriptor = bd.getChildBackupDescriptor("system");

            // check if the /db/system/security collection is in the backup, this must be processed before other /db/system collections
            if(sysDescriptor != null) {
                descriptors.push(sysDescriptor);
                
                final BackupDescriptor secDescriptor = sysDescriptor.getChildBackupDescriptor("security");
                if (secDescriptor != null) {
                    descriptors.push(secDescriptor);

                    // check if the /db/system/security/exist/groups collection is in the backup, this must be processed before other /db/system/security/** collections
                    final BackupDescriptor existGroupsDescriptor = secDescriptor.getChildBackupDescriptor("exist/groups");
                    if (existGroupsDescriptor != null) {
                        descriptors.push(existGroupsDescriptor);
                    }
                }
            }

            contents = null;

            final Properties properties = bd.getProperties();
            if((properties != null ) && "yes".equals(properties.getProperty("incremental", "no"))) {
                final String previous = properties.getProperty("previous", "");

                if(!previous.isEmpty()) {
                    contents = bd.getParentDir().resolve(previous);

                    if(!Files.isReadable(contents)) {
                        throw new IOException("Required part of incremental backup not found: " + contents.toAbsolutePath());
                    }
                }
            }
        } while(contents != null);

        return new BackupPlan(descriptors, roots);
    }
    
    private BackupDescriptor getBackupDescriptor(final Path f) throws IOException {
        final BackupDescriptor bd;
        if(Files.isDirectory(f)) {
            bd = new FileSystemBackupDescriptor(f, f.resolve("db").resolve(BackupDescriptor.COLLECTION_DESCRIPTOR));
        } else if(FileUtils.fileName(f).toLowerCase().endsWith(".zip") || hasZipMagicNumber(f)) {
            bd = new ZipArchiveBackupDescriptor(f);
        } else {
            bd = new FileSystemBackupDescriptor(f, f);
        }
        return bd;
    }

    /**
     * Determines if a file starts with the magic number
     * which indicates that it is a Zip file.
     *
     * @param path the path to the file.
     *
     * @return true if the file is likely a Zip file.
     */
    private boolean hasZipMagicNumber(final Path path) throws IOException {
        try (final InputStream is = Files.newInputStream(path)) {
            final byte[] buf = new byte[4];
            if (is.read(buf) != 4) {
                return false;
            }
            return Arrays.equals(ZIP_FILE_MAGIC_NUMBER, buf);
        }
    }

    private void setAdminCredentials(final DBBroker broker, final String adminPassword) throws EXistException, PermissionDeniedException {
        final SecurityManager securityManager = broker.getBrokerPool().getSecurityManager();
        final Account dba = securityManager.getAccount(SecurityManager.DBA_USER);
        if (dba == null) {
            throw new EXistException("'" + SecurityManager.DBA_USER + "' account can't be found.");
        }
        dba.setCredential(new Password(dba, adminPassword));
        securityManager.updateAccount(dba);
    }
}